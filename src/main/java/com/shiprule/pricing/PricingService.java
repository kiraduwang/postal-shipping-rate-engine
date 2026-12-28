package com.shiprule.pricing;

import com.shiprule.audit.AuditEventPublisher;
import com.shiprule.audit.AuditEventType;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.observability.ShipRuleMetrics;
import com.shiprule.policy.PolicyScreeningResult;
import com.shiprule.policy.ServiceEligibilityEvaluator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class PricingService {

    public static final String DEFAULT_CURRENCY = "USD";

    private final RateLookupJdbcRepository rateLookupJdbcRepository;
    private final PostalZoneService postalZoneService;
    private final RateCalculator rateCalculator;
    private final ServiceEligibilityEvaluator eligibilityEvaluator;
    private final AuditEventPublisher auditEventPublisher;
    private final ShipRuleMetrics metrics;

    public PricingService(
            RateLookupJdbcRepository rateLookupJdbcRepository,
            PostalZoneService postalZoneService,
            RateCalculator rateCalculator,
            ServiceEligibilityEvaluator eligibilityEvaluator,
            AuditEventPublisher auditEventPublisher,
            ShipRuleMetrics metrics
    ) {
        this.rateLookupJdbcRepository = rateLookupJdbcRepository;
        this.postalZoneService = postalZoneService;
        this.rateCalculator = rateCalculator;
        this.eligibilityEvaluator = eligibilityEvaluator;
        this.auditEventPublisher = auditEventPublisher;
        this.metrics = metrics;
    }

    @Transactional
    public QuoteResponse calculateQuote(QuoteRequest request) {
        return issueQuoteInternal(request, null, null, null, null, false);
    }

    /**
     * Policy-aware and snapshot-guarded issuance path used by the Smart Counter workbench.
     * Enforces non-null policy screening, confirmation, rule version, postal zone, and total parity
     * against the exact database RateSnapshot used to compute and audit the issued quote.
     */
    @Transactional
    public QuoteResponse issuePolicyCheckedQuote(
            QuoteRequest request,
            long expectedRuleVersion,
            int expectedPostalZone,
            long expectedTotalCents,
            PolicyScreeningResult screening,
            boolean surfaceHandlingConfirmed
    ) {
        if (screening == null) {
            throw new DomainException(ErrorCode.INVALID_REQUEST, "Policy screening is required for policy-checked quote issuance.");
        }
        return issueQuoteInternal(
                request,
                expectedRuleVersion,
                expectedPostalZone,
                expectedTotalCents,
                screening,
                surfaceHandlingConfirmed
        );
    }

    /**
     * Side-effect-free live rate comparison across all active services.
     * Performs one postal zone lookup and one active-rule query, emitting zero quote audit events.
     */
    @Transactional(readOnly = true)
    public RateComparisonResult compareRates(
            String originZip,
            String destinationZip,
            Integer weightOz,
            PolicyScreeningResult screening
    ) {
        if (weightOz == null || weightOz <= 0) {
            throw new DomainException(ErrorCode.INVALID_REQUEST, "weightOz must be at least 1 ounce.");
        }
        String trimmedOrigin = originZip == null ? "" : originZip.trim();
        String trimmedDestination = destinationZip == null ? "" : destinationZip.trim();
        int postalZone = postalZoneService.resolveZone(trimmedOrigin, trimmedDestination);
        List<RateSnapshot> activeRules = rateLookupJdbcRepository.findAllActive();

        List<RateComparisonOption> options = new ArrayList<>();
        for (RateSnapshot rule : activeRules) {
            ServiceEligibilityEvaluator.Evaluation evaluation =
                    eligibilityEvaluator.evaluate(rule, weightOz, screening);
            RateCalculator.PricingBreakdown breakdown = weightOz <= rule.maxWeightOz()
                    ? rateCalculator.calculate(rule, weightOz, postalZone)
                    : null;
            options.add(new RateComparisonOption(
                    rule.serviceCode(),
                    rule.displayName(),
                    rule.version(),
                    rule.requiresAirEligibility(),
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
                postalZone,
                DEFAULT_CURRENCY,
                options
        );
    }

    private QuoteResponse issueQuoteInternal(
            QuoteRequest request,
            Long expectedRuleVersion,
            Integer expectedPostalZone,
            Long expectedTotalCents,
            PolicyScreeningResult screening,
            boolean surfaceHandlingConfirmed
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

            String normalizedServiceCode = request.serviceCode().trim().toUpperCase(Locale.ROOT);
            int weightOz = request.weightOz();
            String originZip3 = postalZoneService.extractZip3(request.originZip(), "originZip");
            String destinationZip3 = postalZoneService.extractZip3(request.destinationZip(), "destinationZip");

            RateSnapshot rule = rateLookupJdbcRepository.findByServiceCode(normalizedServiceCode)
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

            if (expectedRuleVersion != null && rule.version() != expectedRuleVersion) {
                throw new DomainException(
                        ErrorCode.STALE_VERSION,
                        "Pricing rule for '" + normalizedServiceCode
                                + "' changed since preview (previewed v" + expectedRuleVersion
                                + ", current v" + rule.version() + "). Run Compare Rates again before issuing."
                );
            }

            if (weightOz > rule.maxWeightOz()) {
                throw new DomainException(
                        ErrorCode.WEIGHT_LIMIT_EXCEEDED,
                        "Requested weight " + weightOz + " oz exceeds maximum "
                                + rule.maxWeightOz() + " oz for " + normalizedServiceCode + "."
                );
            }

            if (screening != null) {
                ServiceEligibilityEvaluator.Evaluation evaluation =
                        eligibilityEvaluator.evaluate(rule, weightOz, screening);
                if (evaluation.status() == EligibilityStatus.RESTRICTED
                        || evaluation.status() == EligibilityStatus.INELIGIBLE) {
                    String reason = evaluation.reasons().isEmpty()
                            ? "Service is restricted by shipment compliance policy."
                            : evaluation.reasons().get(0);
                    throw new DomainException(ErrorCode.POLICY_RESTRICTED, reason);
                }
                if (evaluation.status() == EligibilityStatus.CONFIRMATION_REQUIRED && !surfaceHandlingConfirmed) {
                    throw new DomainException(
                            ErrorCode.CONFIRMATION_REQUIRED,
                            "Surface handling confirmation checkbox is required before issuing a quote for restricted contents."
                    );
                }
            }

            int postalZone = postalZoneService.resolveZone(request.originZip(), request.destinationZip());
            RateCalculator.PricingBreakdown breakdown = rateCalculator.calculate(rule, weightOz, postalZone);

            if ((expectedPostalZone != null && postalZone != expectedPostalZone)
                    || (expectedTotalCents != null && breakdown.totalCents() != expectedTotalCents)) {
                throw new DomainException(
                        ErrorCode.STALE_VERSION,
                        "Calculated postal zone or rate total changed since preview. Run Compare Rates again before issuing."
                );
            }

            UUID quoteId = UUID.randomUUID();
            QuoteResponse response = new QuoteResponse(
                    quoteId,
                    rule.serviceCode(),
                    weightOz,
                    postalZone,
                    breakdown.baseRateCents(),
                    breakdown.weightChargeCents(),
                    breakdown.zoneSurchargeCents(),
                    breakdown.totalCents(),
                    DEFAULT_CURRENCY,
                    rule.version()
            );

            Map<String, Object> auditPayload = new LinkedHashMap<>();
            auditPayload.put("quoteId", quoteId.toString());
            auditPayload.put("serviceCode", rule.serviceCode());
            auditPayload.put("ruleVersion", rule.version());
            auditPayload.put("baseRateCents", rule.baseRateCents());
            auditPayload.put("perOunceCents", rule.perOunceCents());
            auditPayload.put("perZoneCents", rule.perZoneCents());
            auditPayload.put("weightOz", weightOz);
            auditPayload.put("originZip3", originZip3);
            auditPayload.put("destinationZip3", destinationZip3);
            auditPayload.put("postalZone", postalZone);
            auditPayload.put("weightChargeCents", breakdown.weightChargeCents());
            auditPayload.put("zoneSurchargeCents", breakdown.zoneSurchargeCents());
            auditPayload.put("totalCents", breakdown.totalCents());
            auditPayload.put("currency", DEFAULT_CURRENCY);
            if (screening != null) {
                auditPayload.put("policyFlagCount", screening.findings().size());
                auditPayload.put("surfaceHandlingConfirmed", surfaceHandlingConfirmed);
            }

            auditEventPublisher.enqueue(AuditEventType.QUOTE_ISSUED, quoteId.toString(), auditPayload);
            metrics.recordQuoteIssued(rule.serviceCode());

            return response;
        } catch (DomainException ex) {
            metrics.recordQuoteRejected(ex.getErrorCode());
            throw ex;
        }
    }
}
