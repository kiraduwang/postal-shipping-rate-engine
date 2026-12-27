package com.shiprule.pricing;

import com.shiprule.audit.AuditEventPublisher;
import com.shiprule.audit.AuditEventType;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.observability.ShipRuleMetrics;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class PricingService {

    public static final String DEFAULT_CURRENCY = "USD";

    private final RateLookupJdbcRepository rateLookupJdbcRepository;
    private final PostalZoneService postalZoneService;
    private final RateCalculator rateCalculator;
    private final AuditEventPublisher auditEventPublisher;
    private final ShipRuleMetrics metrics;

    public PricingService(
            RateLookupJdbcRepository rateLookupJdbcRepository,
            PostalZoneService postalZoneService,
            RateCalculator rateCalculator,
            AuditEventPublisher auditEventPublisher,
            ShipRuleMetrics metrics
    ) {
        this.rateLookupJdbcRepository = rateLookupJdbcRepository;
        this.postalZoneService = postalZoneService;
        this.rateCalculator = rateCalculator;
        this.auditEventPublisher = auditEventPublisher;
        this.metrics = metrics;
    }

    @Transactional
    public QuoteResponse calculateQuote(QuoteRequest request) {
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

            if (weightOz > rule.maxWeightOz()) {
                throw new DomainException(
                        ErrorCode.WEIGHT_LIMIT_EXCEEDED,
                        "Requested weight " + weightOz + " oz exceeds maximum "
                                + rule.maxWeightOz() + " oz for " + normalizedServiceCode + "."
                );
            }

            int postalZone = postalZoneService.resolveZone(request.originZip(), request.destinationZip());
            RateCalculator.PricingBreakdown breakdown = rateCalculator.calculate(rule, weightOz, postalZone);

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

            auditEventPublisher.enqueue(AuditEventType.QUOTE_ISSUED, quoteId.toString(), auditPayload);
            metrics.recordQuoteIssued(rule.serviceCode());

            return response;
        } catch (DomainException ex) {
            metrics.recordQuoteRejected(ex.getErrorCode());
            throw ex;
        }
    }
}
