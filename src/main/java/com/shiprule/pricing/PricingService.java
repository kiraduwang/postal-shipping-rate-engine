package com.shiprule.pricing;

import com.shiprule.audit.AuditEventPublisher;
import com.shiprule.audit.AuditEventType;
import com.shiprule.audit.payload.QuoteIssuedPayload;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.observability.ShipRuleMetrics;
import com.shiprule.policy.PolicyScreener;
import com.shiprule.policy.PolicyScreeningResult;
import com.shiprule.policy.ScreeningStatus;
import com.shiprule.policy.ServiceEligibilityEvaluator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class PricingService {

    public static final String DEFAULT_CURRENCY = "USD";

    private final RateLookupJdbcRepository rateLookupJdbcRepository;
    private final PostalZoneService postalZoneService;
    private final BillableWeightCalculator billableWeightCalculator;
    private final RateCalculator rateCalculator;
    private final ServiceEligibilityEvaluator eligibilityEvaluator;
    private final AuditEventPublisher auditEventPublisher;
    private final ShipRuleMetrics metrics;

    public PricingService(
            RateLookupJdbcRepository rateLookupJdbcRepository,
            PostalZoneService postalZoneService,
            BillableWeightCalculator billableWeightCalculator,
            RateCalculator rateCalculator,
            ServiceEligibilityEvaluator eligibilityEvaluator,
            AuditEventPublisher auditEventPublisher,
            ShipRuleMetrics metrics
    ) {
        this.rateLookupJdbcRepository = rateLookupJdbcRepository;
        this.postalZoneService = postalZoneService;
        this.billableWeightCalculator = billableWeightCalculator;
        this.rateCalculator = rateCalculator;
        this.eligibilityEvaluator = eligibilityEvaluator;
        this.auditEventPublisher = auditEventPublisher;
        this.metrics = metrics;
    }

    /**
     * Financial pricing quote used by REST (/api/v1/rates/quote) and legacy SOAP (/ws).
     * Records policyScreened=false in the audit trail to distinguish financial pricing from clerk acceptance.
     */
    @Transactional
    public QuoteResponse calculateQuote(QuoteRequest request) {
        return issueQuoteInternal(request, null, null, null, false);
    }

    /**
     * Policy-aware and snapshot-guarded issuance path used by the Smart Counter workbench.
     * Acquires a PostgreSQL FOR SHARE row lock on the selected rule so concurrent rule edits
     * cannot commit mid-issuance, enforces screening + confirmations, and verifies preview parity.
     */
    @Transactional
    public QuoteResponse issuePolicyCheckedQuote(
            QuoteRequest request,
            PreviewGuard previewGuard,
            PolicyScreeningResult screening,
            ClerkConfirmation confirmation
    ) {
        if (previewGuard == null) {
            throw new DomainException(ErrorCode.INVALID_REQUEST, "Preview guard snapshot is required for policy-checked issuance.");
        }
        if (screening == null) {
            throw new DomainException(ErrorCode.INVALID_REQUEST, "Policy screening is required for policy-checked quote issuance.");
        }
        if (confirmation == null) {
            throw new DomainException(ErrorCode.INVALID_REQUEST, "Clerk confirmation state is required.");
        }
        return issueQuoteInternal(request, previewGuard, screening, confirmation, true);
    }

    /**
     * Side-effect-free live rate comparison across all active services (with optional dimensions & screening).
     * Performs one postal zone lookup and one active-rule query, emitting zero quote audit events.
     */
    @Transactional(readOnly = true)
    public RateComparisonResult compareRates(
            String originZip,
            String destinationZip,
            Integer weightOz,
            PackageDimensions dimensions,
            PolicyScreeningResult screening
    ) {
        if (weightOz == null || weightOz <= 0) {
            throw new DomainException(ErrorCode.INVALID_REQUEST, "weightOz must be at least 1 ounce.");
        }
        if (screening == null) {
            throw new DomainException(ErrorCode.INVALID_REQUEST, "PolicyScreeningResult must not be null.");
        }

        String trimmedOrigin = originZip == null ? "" : originZip.trim();
        String trimmedDestination = destinationZip == null ? "" : destinationZip.trim();
        PostalZoneService.ResolvedPostalRoute route = postalZoneService.resolveRoute(trimmedOrigin, trimmedDestination);
        List<RateSnapshot> activeRules = rateLookupJdbcRepository.findAllActive();

        List<RateComparisonOption> options = new ArrayList<>();
        for (RateSnapshot rule : activeRules) {
            BillableWeight billable = billableWeightCalculator.calculate(weightOz, dimensions, rule);
            ServiceEligibilityEvaluator.Evaluation evaluation =
                    eligibilityEvaluator.evaluate(rule, billable.billableWeightOz(), screening);
            RateCalculator.PricingBreakdown breakdown = billable.billableWeightOz() <= rule.maxWeightOz()
                    ? rateCalculator.calculate(rule, billable.billableWeightOz(), route.postalZone())
                    : null;
            options.add(new RateComparisonOption(
                    rule.serviceCode(),
                    rule.displayName(),
                    rule.version(),
                    rule.requiresAirEligibility(),
                    rule.dimensionalEnabled(),
                    billable,
                    evaluation.status(),
                    evaluation.reasons(),
                    breakdown
            ));
        }

        options.sort(Comparator
                .comparingInt((RateComparisonOption opt) -> opt.isIssuable() ? 0 : 1)
                .thenComparingLong(opt -> opt.breakdown() != null ? opt.breakdown().totalCents() : Long.MAX_VALUE)
                .thenComparing(RateComparisonOption::serviceCode));

        return new RateComparisonResult(
                trimmedOrigin,
                trimmedDestination,
                weightOz,
                dimensions,
                route.postalZone(),
                DEFAULT_CURRENCY,
                screening.status(),
                options
        );
    }

    public RateComparisonResult compareRates(
            String originZip,
            String destinationZip,
            Integer weightOz,
            PolicyScreeningResult screening
    ) {
        return compareRates(originZip, destinationZip, weightOz, null, screening);
    }

    private QuoteResponse issueQuoteInternal(
            QuoteRequest request,
            PreviewGuard previewGuard,
            PolicyScreeningResult screening,
            ClerkConfirmation confirmation,
            boolean lockRuleForShare
    ) {
        try {
            if (request == null) {
                throw new DomainException(ErrorCode.INVALID_REQUEST, "Quote request must not be null.");
            }
            if (request.serviceCode() == null || request.serviceCode().isBlank()) {
                throw new DomainException(ErrorCode.INVALID_REQUEST, "serviceCode is required.");
            }
            if (request.weightOz() == null || request.weightOz() <= 0) {
                throw new DomainException(ErrorCode.INVALID_REQUEST, "weightOz must be at least 1 ounce.");
            }

            PackageDimensions dimensions = PackageDimensions.fromNullable(
                    request.lengthIn(), request.widthIn(), request.heightIn()
            );

            String normalizedServiceCode = request.serviceCode().trim().toUpperCase(Locale.ROOT);
            int actualWeightOz = request.weightOz();
            PostalZoneService.ResolvedPostalRoute route =
                    postalZoneService.resolveRoute(request.originZip(), request.destinationZip());

            RateSnapshot rule = (lockRuleForShare
                    ? rateLookupJdbcRepository.findByServiceCodeForShare(normalizedServiceCode)
                    : rateLookupJdbcRepository.findByServiceCode(normalizedServiceCode))
                    .orElseThrow(() -> new DomainException(
                            ErrorCode.SERVICE_NOT_FOUND,
                            "Shipping service '" + normalizedServiceCode + "' was not found."
                    ));

            if (!rule.active()) {
                throw new DomainException(
                        ErrorCode.SERVICE_INACTIVE,
                        "Shipping service '" + normalizedServiceCode + "' is currently inactive."
                );
            }

            if (previewGuard != null && rule.version() != previewGuard.ruleVersion()) {
                throw new DomainException(
                        ErrorCode.STALE_VERSION,
                        "Pricing rule for '" + normalizedServiceCode
                                + "' changed since preview (previewed v" + previewGuard.ruleVersion()
                                + ", current v" + rule.version() + "). Run Compare Rates again before issuing."
                );
            }

            BillableWeight billable = billableWeightCalculator.calculate(actualWeightOz, dimensions, rule);

            if (billable.billableWeightOz() > rule.maxWeightOz()) {
                throw new DomainException(
                        ErrorCode.WEIGHT_LIMIT_EXCEEDED,
                        "Billable weight " + billable.billableWeightOz() + " oz exceeds maximum "
                                + rule.maxWeightOz() + " oz for " + normalizedServiceCode + "."
                );
            }

            boolean surfaceConfirmed = confirmation != null && confirmation.surfaceHandlingConfirmed();
            boolean detailsVerified = confirmation != null && confirmation.shipmentDetailsVerified();

            if (screening != null) {
                ServiceEligibilityEvaluator.Evaluation evaluation =
                        eligibilityEvaluator.evaluate(rule, billable.billableWeightOz(), screening);
                if (evaluation.status() == EligibilityStatus.RESTRICTED
                        || evaluation.status() == EligibilityStatus.INELIGIBLE) {
                    String reason = evaluation.reasons().isEmpty()
                            ? "Service is restricted by shipment compliance policy."
                            : evaluation.reasons().get(0);
                    throw new DomainException(ErrorCode.POLICY_RESTRICTED, reason);
                }
                if (evaluation.status() == EligibilityStatus.CONFIRMATION_REQUIRED && !surfaceConfirmed) {
                    throw new DomainException(
                            ErrorCode.CONFIRMATION_REQUIRED,
                            "Surface handling confirmation checkbox is required before issuing a quote for restricted contents."
                    );
                }
            }

            RateCalculator.PricingBreakdown breakdown =
                    rateCalculator.calculate(rule, billable.billableWeightOz(), route.postalZone());

            if (previewGuard != null && (route.postalZone() != previewGuard.postalZone()
                    || breakdown.totalCents() != previewGuard.totalCents()
                    || billable.billableWeightOz() != previewGuard.billableWeightOz())) {
                throw new DomainException(
                        ErrorCode.STALE_VERSION,
                        "Calculated postal zone, billable weight, or rate total changed since preview. Run Compare Rates again before issuing."
                );
            }

            UUID quoteId = UUID.randomUUID();
            QuoteResponse response = new QuoteResponse(
                    quoteId,
                    rule.serviceCode(),
                    actualWeightOz,
                    billable.billableWeightOz(),
                    billable.dimensionalWeightOz(),
                    billable.dimensionalPricingApplied(),
                    route.postalZone(),
                    breakdown.baseRateCents(),
                    breakdown.weightChargeCents(),
                    breakdown.zoneSurchargeCents(),
                    breakdown.totalCents(),
                    DEFAULT_CURRENCY,
                    rule.version()
            );

            QuoteIssuedPayload auditPayload = new QuoteIssuedPayload(
                    quoteId.toString(),
                    rule.serviceCode(),
                    rule.version(),
                    rule.baseRateCents(),
                    rule.perOunceCents(),
                    rule.perZoneCents(),
                    rule.requiresAirEligibility(),
                    rule.dimensionalEnabled(),
                    rule.dimensionalDivisor(),
                    rule.dimensionalThresholdCubicIn(),
                    actualWeightOz,
                    actualWeightOz,
                    billable.cubicInches(),
                    billable.dimensionalWeightOz(),
                    billable.billableWeightOz(),
                    billable.dimensionalPricingApplied(),
                    route.originZip3(),
                    route.destinationZip3(),
                    route.postalZone(),
                    breakdown.weightChargeCents(),
                    breakdown.zoneSurchargeCents(),
                    breakdown.totalCents(),
                    DEFAULT_CURRENCY,
                    screening != null && screening.screened(),
                    screening != null ? PolicyScreener.POLICY_VERSION : null,
                    screening != null ? screening.status().name() : ScreeningStatus.NOT_SCREENED.name(),
                    screening != null ? screening.findings().size() : 0,
                    screening != null ? screening.ruleCodes() : List.of(),
                    surfaceConfirmed,
                    detailsVerified
            );

            auditEventPublisher.enqueue(AuditEventType.QUOTE_ISSUED, quoteId.toString(), auditPayload);
            recordQuoteIssuedAfterCommit(rule.serviceCode());

            return response;
        } catch (DomainException ex) {
            metrics.recordQuoteRejected(ex.getErrorCode());
            throw ex;
        }
    }

    private void recordQuoteIssuedAfterCommit(String serviceCode) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safeRecordQuoteIssued(serviceCode);
                }
            });
        } else {
            safeRecordQuoteIssued(serviceCode);
        }
    }

    private void safeRecordQuoteIssued(String serviceCode) {
        try {
            metrics.recordQuoteIssued(serviceCode);
        } catch (RuntimeException ignored) {
            // Never fail or release reservations after DB commit due to telemetry registry issues.
        }
    }

    public record PreviewGuard(long ruleVersion, int postalZone, int billableWeightOz, long totalCents) {
    }

    public record ClerkConfirmation(boolean shipmentDetailsVerified, boolean surfaceHandlingConfirmed) {
    }
}
