package com.shiprule.clerk;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.observability.CorrelationIdContext;
import com.shiprule.policy.PolicyFinding;
import com.shiprule.policy.PolicyScreener;
import com.shiprule.policy.PolicyScreeningResult;
import com.shiprule.pricing.PricingService;
import com.shiprule.pricing.QuoteRequest;
import com.shiprule.pricing.QuoteResponse;
import com.shiprule.review.ManualReview;
import com.shiprule.review.ManualReviewService;
import org.springframework.stereotype.Service;

import java.io.Serializable;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

@Service
public class ClerkQuoteService {

    private final PolicyScreener policyScreener;
    private final PricingService pricingService;
    private final ManualReviewService manualReviewService;
    private final ObjectMapper objectMapper;

    public ClerkQuoteService(
            PolicyScreener policyScreener,
            PricingService pricingService,
            ManualReviewService manualReviewService,
            ObjectMapper objectMapper
    ) {
        this.policyScreener = policyScreener;
        this.pricingService = pricingService;
        this.manualReviewService = manualReviewService;
        this.objectMapper = objectMapper;
    }

    public IssuedQuoteReceipt issueQuote(
            ClerkPreviewSnapshot preview,
            String serviceCode,
            boolean surfaceHandlingConfirmed,
            boolean shipmentDetailsConfirmed
    ) {
        if (preview == null || preview.isExpired(Instant.now()) || !preview.hasRateComparison()) {
            throw new DomainException(
                    ErrorCode.STALE_VERSION,
                    "Preview session expired, incomplete, or already used. Run Analyze or Compare Rates again before issuing."
            );
        }
        if (preview.requiresClerkVerification() && !shipmentDetailsConfirmed) {
            throw new DomainException(
                    ErrorCode.CONFIRMATION_REQUIRED,
                    "Low-confidence or fallback AI extraction requires explicit clerk verification before issuing a quote."
            );
        }
        if (serviceCode == null || serviceCode.isBlank()) {
            throw new DomainException(ErrorCode.INVALID_REQUEST, "Shipping service code is required.");
        }

        String normalizedCode = serviceCode.trim().toUpperCase(Locale.ROOT);
        Long previewedVersion = preview.previewedRuleVersions().get(normalizedCode);
        Long previewedTotal = preview.previewedTotalsCents().get(normalizedCode);
        if (previewedVersion == null || previewedTotal == null) {
            throw new DomainException(
                    ErrorCode.INVALID_REQUEST,
                    "Service '" + normalizedCode + "' was not part of the active rate comparison preview."
            );
        }

        // Always re-screen both raw intake and structured contents server-side at issuance time.
        PolicyScreeningResult authoritativeScreening = policyScreener.screen(
                preview.rawIntakeText(),
                preview.contentsDescription()
        );

        QuoteRequest quoteRequest = new QuoteRequest(
                normalizedCode,
                preview.weightOz(),
                preview.originZip(),
                preview.destinationZip()
        );

        String issuanceCorrelationId = CorrelationIdContext.currentOrGenerate();
        QuoteResponse quote = pricingService.issuePolicyCheckedQuote(
                quoteRequest,
                previewedVersion,
                preview.postalZone(),
                previewedTotal,
                authoritativeScreening,
                surfaceHandlingConfirmed
        );

        return new IssuedQuoteReceipt(
                quote,
                preview.originZip(),
                preview.destinationZip(),
                issuanceCorrelationId,
                surfaceHandlingConfirmed
        );
    }

    public ManualReview submitManualReview(ClerkPreviewSnapshot analysisSnapshot) {
        if (analysisSnapshot == null || analysisSnapshot.isExpired(Instant.now())) {
            throw new DomainException(
                    ErrorCode.STALE_VERSION,
                    "Analysis session expired or was already submitted. Run Analyze or Compare Rates again."
            );
        }

        String raw = analysisSnapshot.rawIntakeText() == null ? "" : analysisSnapshot.rawIntakeText().trim();
        String contents = analysisSnapshot.contentsDescription() == null ? "" : analysisSnapshot.contentsDescription().trim();
        if (raw.isEmpty() && contents.isEmpty()) {
            throw new DomainException(
                    ErrorCode.INVALID_REQUEST,
                    "Enter shipment intake text or contents description before routing to manual review."
            );
        }

        // Re-screen server-side so stored policy codes and escalation category are always authoritative.
        PolicyScreeningResult screening = policyScreener.screen(raw, contents);
        List<String> policyRuleCodes = screening.findings().stream()
                .map(PolicyFinding::ruleCode)
                .toList();

        String category = deriveReasonCategory(screening, analysisSnapshot.aiStatus());
        String humanReason = switch (category) {
            case "CLERK_PROHIBITED_HAZMAT" -> "Clerk escalated prohibited hazardous material for compliance review.";
            case "CLERK_AMBIGUOUS_HAZMAT" -> "Clerk escalated ambiguous hazardous contents for compliance review.";
            case "CLERK_AI_UNAVAILABLE" -> "Clerk routed intake to manual review while AI provider was unavailable.";
            default -> "Clerk requested manual review for shipment intake verification.";
        };

        Double safeConfidence = analysisSnapshot.aiConfidence();
        if (safeConfidence != null && (!Double.isFinite(safeConfidence) || safeConfidence < 0.0 || safeConfidence > 1.0)) {
            safeConfidence = null;
        }

        ClerkReviewPayload structuredPayload = new ClerkReviewPayload(
                raw,
                contents,
                analysisSnapshot.originZip(),
                analysisSnapshot.destinationZip(),
                analysisSnapshot.weightOz(),
                policyRuleCodes
        );
        String serializedPayload;
        try {
            serializedPayload = objectMapper.writeValueAsString(structuredPayload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize structured clerk review payload", ex);
        }

        return manualReviewService.queueForReview(serializedPayload, humanReason, safeConfidence, category);
    }

    private String deriveReasonCategory(PolicyScreeningResult screening, ClerkIntakeService.AiStatus aiStatus) {
        if (screening.prohibited()) {
            return "CLERK_PROHIBITED_HAZMAT";
        }
        if (screening.requiresManualReview()) {
            return "CLERK_AMBIGUOUS_HAZMAT";
        }
        if (aiStatus == ClerkIntakeService.AiStatus.UNAVAILABLE || aiStatus == ClerkIntakeService.AiStatus.PROVIDER_ERROR) {
            return "CLERK_AI_UNAVAILABLE";
        }
        return "CLERK_MANUAL_ESCALATION";
    }

    public record ClerkReviewPayload(
            String rawIntakeText,
            String contentsDescription,
            String originZip,
            String destinationZip,
            Integer weightOz,
            List<String> policyRuleCodes
    ) {
    }

    public record IssuedQuoteReceipt(
            QuoteResponse quote,
            String originZip,
            String destinationZip,
            String correlationId,
            boolean surfaceHandlingConfirmed
    ) implements Serializable {
    }
}
