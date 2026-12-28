package com.shiprule.clerk;

import com.shiprule.config.DomainConstraints;
import com.shiprule.error.DomainException;
import com.shiprule.policy.PolicyScreener;
import com.shiprule.policy.PolicyScreeningResult;
import com.shiprule.pricing.PackageDimensions;
import com.shiprule.pricing.PricingService;
import com.shiprule.pricing.RateComparisonResult;
import com.shiprule.shipment.AiUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Side-effect-free intake analysis and deterministic rate comparison for the Smart Counter.
 * Never persists manual reviews or emits QUOTE_ISSUED events during preview/analysis.
 */
@Service
public class ClerkIntakeService {

    private static final Logger log = LoggerFactory.getLogger(ClerkIntakeService.class);

    private final ClerkIntakeExtractor clerkIntakeExtractor;
    private final DeterministicIntakeParser deterministicParser;
    private final PolicyScreener policyScreener;
    private final PricingService pricingService;
    private final double confidenceThreshold;

    public ClerkIntakeService(
            ClerkIntakeExtractor clerkIntakeExtractor,
            DeterministicIntakeParser deterministicParser,
            PolicyScreener policyScreener,
            PricingService pricingService,
            @Value("${shiprule.ai.confidence-threshold:0.85}") double confidenceThreshold
    ) {
        if (!Double.isFinite(confidenceThreshold) || confidenceThreshold < 0.0 || confidenceThreshold > 1.0) {
            throw new IllegalArgumentException("shiprule.ai.confidence-threshold must be finite and within [0.0, 1.0].");
        }
        this.clerkIntakeExtractor = clerkIntakeExtractor;
        this.deterministicParser = deterministicParser;
        this.policyScreener = policyScreener;
        this.pricingService = pricingService;
        this.confidenceThreshold = confidenceThreshold;
    }

    /**
     * Intentionally non-transactional so external AI calls never hold open a DB connection.
     */
    public ClerkAnalysisResult analyze(ClerkIntakeForm submittedForm) {
        ClerkIntakeForm merged = copyForm(submittedForm);
        // Preserve any prior unverified extraction state across repeated Analyze submissions (H2).
        boolean priorPendingVerification = merged.isPendingVerification();
        String rawText = merged.getRawIntakeText().trim();

        AiStatus aiStatus;
        String aiBannerMessage;
        Double aiConfidence = null;
        boolean aiRecommendedReview = false;
        boolean extractedPricingFieldsAutomatically = false;
        List<String> extractionNotes = new ArrayList<>();

        if (rawText.isEmpty()) {
            aiStatus = AiStatus.SKIPPED;
            aiBannerMessage = "No natural-language intake text supplied. Running deterministic policy screening and rate comparison on the structured fields.";
        } else {
            try {
                ClerkExtraction extraction = clerkIntakeExtractor.extract(rawText);
                if (extraction == null
                        || extraction.confidence() == null
                        || extraction.needsHumanReview() == null
                        || !Double.isFinite(extraction.confidence())
                        || extraction.confidence() < 0.0
                        || extraction.confidence() > 1.0) {
                    aiStatus = AiStatus.LOW_CONFIDENCE;
                    aiRecommendedReview = true;
                    aiBannerMessage = "AI returned incomplete validation metadata. Falling back to deterministic parsing—verify details or route to manual review.";
                    extractedPricingFieldsAutomatically = applyDeterministicFallback(rawText, merged, extractionNotes);
                } else {
                    aiConfidence = extraction.confidence();
                    extractedPricingFieldsAutomatically = mergeAiExtraction(extraction, merged, extractionNotes);
                    // Always run deterministic dimension extraction even when AI succeeded (H3).
                    if (applyDeterministicDimensions(rawText, merged, extractionNotes)) {
                        extractedPricingFieldsAutomatically = true;
                    }
                    if (Boolean.TRUE.equals(extraction.needsHumanReview()) || extraction.confidence() < confidenceThreshold) {
                        aiStatus = AiStatus.LOW_CONFIDENCE;
                        aiRecommendedReview = true;
                        aiBannerMessage = String.format(
                                Locale.ROOT,
                                "AI extraction confidence %.2f (or review flag) requires clerk verification before issuing, or you may route to Manual Review.",
                                extraction.confidence()
                        );
                    } else {
                        aiStatus = AiStatus.AI_EXTRACTED;
                        aiBannerMessage = String.format(
                                Locale.ROOT,
                                "AI extracted shipment fields (confidence %.2f). Deterministic policy screening and rate comparison completed.",
                                extraction.confidence()
                        );
                    }
                }
            } catch (AiUnavailableException ex) {
                aiStatus = AiStatus.UNAVAILABLE;
                extractedPricingFieldsAutomatically = applyDeterministicFallback(rawText, merged, extractionNotes);
                aiBannerMessage = "AI provider unavailable. Deterministic policy screening and rate comparison ran locally—verify extracted fields or route to Manual Review.";
            } catch (Exception ex) {
                log.warn("Clerk AI extraction failed ({}); falling back to deterministic parser", ex.getClass().getSimpleName());
                aiStatus = AiStatus.PROVIDER_ERROR;
                aiRecommendedReview = true;
                extractedPricingFieldsAutomatically = applyDeterministicFallback(rawText, merged, extractionNotes);
                aiBannerMessage = "AI provider error or timeout. Deterministic fallback ran locally—verify details or route to Manual Review.";
            }
        }

        boolean requiresClerkVerification = priorPendingVerification
                || aiStatus == AiStatus.LOW_CONFIDENCE
                || aiStatus == AiStatus.PROVIDER_ERROR
                || extractedPricingFieldsAutomatically;

        merged.setPendingVerification(requiresClerkVerification);
        return evaluateAndCompare(
                merged,
                aiStatus,
                aiBannerMessage,
                aiConfidence,
                aiRecommendedReview,
                requiresClerkVerification,
                extractionNotes
        );
    }

    public ClerkAnalysisResult compareOnly(ClerkIntakeForm submittedForm) {
        ClerkIntakeForm form = copyForm(submittedForm);
        boolean preserveVerification = form.isPendingVerification();
        String banner = preserveVerification
                ? "Deterministic policy screening and live rate comparison refreshed (verification still required for previously auto-extracted fields)."
                : "Deterministic policy screening and live rate comparison completed (no AI call made).";
        return evaluateAndCompare(
                form,
                AiStatus.SKIPPED,
                banner,
                null,
                false,
                preserveVerification,
                List.of()
        );
    }

    private ClerkAnalysisResult evaluateAndCompare(
            ClerkIntakeForm form,
            AiStatus aiStatus,
            String aiBannerMessage,
            Double aiConfidence,
            boolean aiRecommendedReview,
            boolean requiresClerkVerification,
            List<String> extractionNotes
    ) {
        PolicyScreeningResult screening = policyScreener.screen(
                form.getRawIntakeText(),
                form.getContentsDescription()
        );

        List<String> missingFields = new ArrayList<>();
        if (!DomainConstraints.isValidZip(form.getOriginZip())) {
            missingFields.add("Origin ZIP (5-digit or ZIP+4)");
        }
        if (!DomainConstraints.isValidZip(form.getDestinationZip())) {
            missingFields.add("Destination ZIP (5-digit or ZIP+4)");
        }
        if (form.getWeightOz() == null || form.getWeightOz() <= 0) {
            missingFields.add("Weight (positive whole ounces)");
        }

        RateComparisonResult comparison = null;
        String comparisonError = null;
        PackageDimensions dimensions = null;
        try {
            dimensions = PackageDimensions.fromNullable(form.getLengthIn(), form.getWidthIn(), form.getHeightIn());
        } catch (DomainException ex) {
            comparisonError = ex.getMessage();
        }

        if (missingFields.isEmpty() && comparisonError == null) {
            try {
                comparison = pricingService.compareRates(
                        form.getOriginZip(),
                        form.getDestinationZip(),
                        form.getWeightOz(),
                        dimensions,
                        screening
                );
            } catch (DomainException ex) {
                comparisonError = ex.getMessage();
            }
        }

        boolean suggestManualReview = aiRecommendedReview
                || screening.prohibited()
                || screening.requiresManualReview()
                || !missingFields.isEmpty();

        return new ClerkAnalysisResult(
                form,
                aiStatus,
                aiBannerMessage,
                aiConfidence,
                screening,
                comparison,
                missingFields,
                comparisonError,
                extractionNotes,
                requiresClerkVerification,
                suggestManualReview
        );
    }

    private boolean applyDeterministicFallback(String rawText, ClerkIntakeForm form, List<String> notes) {
        DeterministicIntakeParser.ParsedFields parsed = deterministicParser.parse(rawText);
        boolean autoFilledPricingField = false;

        if (form.getOriginZip().isBlank() && DomainConstraints.isValidZip(parsed.originZip())) {
            form.setOriginZip(parsed.originZip());
            autoFilledPricingField = true;
            notes.add("Deterministic parser populated origin ZIP " + parsed.originZip() + " (clerk verification required).");
        }
        if (form.getDestinationZip().isBlank() && DomainConstraints.isValidZip(parsed.destinationZip())) {
            form.setDestinationZip(parsed.destinationZip());
            autoFilledPricingField = true;
            notes.add("Deterministic parser populated destination ZIP " + parsed.destinationZip() + " (clerk verification required).");
        }
        if (form.getWeightOz() == null) {
            if (parsed.weightOz() != null && parsed.weightOz() > 0 && parsed.weightOz() <= DomainConstraints.MAX_WEIGHT_OZ) {
                form.setWeightOz(parsed.weightOz());
                autoFilledPricingField = true;
                notes.add("Deterministic parser populated weight " + parsed.weightOz() + " oz (clerk verification required).");
            } else if (parsed.weightStatus() != DeterministicIntakeParser.WeightParseStatus.MISSING
                    && parsed.weightStatus() != DeterministicIntakeParser.WeightParseStatus.VALID) {
                notes.add("Skipped ambiguous or unsupported weight expression (" + parsed.weightStatus() + "); enter exact whole ounces manually.");
            }
        }
        if (form.getLengthIn() == null && form.getWidthIn() == null && form.getHeightIn() == null) {
            if (parsed.lengthIn() != null && parsed.widthIn() != null && parsed.heightIn() != null) {
                form.setLengthIn(parsed.lengthIn());
                form.setWidthIn(parsed.widthIn());
                form.setHeightIn(parsed.heightIn());
                autoFilledPricingField = true;
                notes.add("Deterministic parser populated dimensions " + parsed.lengthIn() + "×"
                        + parsed.widthIn() + "×" + parsed.heightIn() + " in (clerk verification required).");
            } else if (parsed.unsupportedDimensionUnit()) {
                notes.add("Skipped non-inch box dimensions (only whole inches are supported); convert and enter dimensions manually.");
            }
        }
        if (form.getContentsDescription().isBlank() && parsed.contentsDescription() != null && !parsed.contentsDescription().isBlank()) {
            form.setContentsDescription(parsed.contentsDescription());
            if (parsed.contentsTruncated()) {
                notes.add("Extracted contents description exceeded 1,000 characters and was truncated; review full intake text.");
            }
        }
        return autoFilledPricingField;
    }

    private boolean applyDeterministicDimensions(String rawText, ClerkIntakeForm form, List<String> notes) {
        if (form.getLengthIn() != null || form.getWidthIn() != null || form.getHeightIn() != null) {
            return false;
        }
        DeterministicIntakeParser.DimensionParseResult dims = deterministicParser.parseDimensions(rawText);
        if (dims.hasDimensions()) {
            form.setLengthIn(dims.lengthIn());
            form.setWidthIn(dims.widthIn());
            form.setHeightIn(dims.heightIn());
            notes.add("Deterministic parser extracted dimensions " + dims.lengthIn() + "×"
                    + dims.widthIn() + "×" + dims.heightIn() + " in alongside AI intake (clerk verification required).");
            return true;
        }
        if (dims.unsupportedUnitDetected()) {
            notes.add("Skipped non-inch box dimensions (only whole inches are supported); convert and enter dimensions manually.");
        }
        return false;
    }

    private boolean mergeAiExtraction(ClerkExtraction extraction, ClerkIntakeForm form, List<String> notes) {
        boolean autoFilledPricingField = false;
        if (DomainConstraints.isValidZip(extraction.originZip())) {
            String candidate = extraction.originZip().trim();
            if (form.getOriginZip().isBlank()) {
                form.setOriginZip(candidate);
                autoFilledPricingField = true;
            } else if (!form.getOriginZip().equals(candidate)) {
                notes.add("Kept manual origin ZIP " + form.getOriginZip() + " (AI suggested " + candidate + ").");
            }
        }
        if (DomainConstraints.isValidZip(extraction.destinationZip())) {
            String candidate = extraction.destinationZip().trim();
            if (form.getDestinationZip().isBlank()) {
                form.setDestinationZip(candidate);
                autoFilledPricingField = true;
            } else if (!form.getDestinationZip().equals(candidate)) {
                notes.add("Kept manual destination ZIP " + form.getDestinationZip() + " (AI suggested " + candidate + ").");
            }
        }
        if (extraction.weightOz() != null && extraction.weightOz() > 0 && extraction.weightOz() <= DomainConstraints.MAX_WEIGHT_OZ) {
            if (form.getWeightOz() == null) {
                form.setWeightOz(extraction.weightOz());
                autoFilledPricingField = true;
            } else if (!form.getWeightOz().equals(extraction.weightOz())) {
                notes.add("Kept manual weight " + form.getWeightOz() + " oz (AI suggested " + extraction.weightOz() + " oz).");
            }
        }
        if (extraction.contentsDescription() != null && !extraction.contentsDescription().isBlank()) {
            String candidate = extraction.contentsDescription().trim();
            if (candidate.length() > 1000) {
                candidate = candidate.substring(0, 1000);
                notes.add("AI contents description exceeded 1,000 characters and was truncated.");
            }
            if (form.getContentsDescription().isBlank()) {
                form.setContentsDescription(candidate);
            }
        }
        return autoFilledPricingField;
    }

    private ClerkIntakeForm copyForm(ClerkIntakeForm source) {
        ClerkIntakeForm copy = new ClerkIntakeForm();
        if (source != null) {
            copy.setRawIntakeText(source.getRawIntakeText());
            copy.setOriginZip(source.getOriginZip());
            copy.setDestinationZip(source.getDestinationZip());
            copy.setWeightOz(source.getWeightOz());
            copy.setLengthIn(source.getLengthIn());
            copy.setWidthIn(source.getWidthIn());
            copy.setHeightIn(source.getHeightIn());
            copy.setContentsDescription(source.getContentsDescription());
            copy.setPendingVerification(source.isPendingVerification());
        }
        return copy;
    }

    public enum AiStatus {
        AI_EXTRACTED,
        LOW_CONFIDENCE,
        UNAVAILABLE,
        PROVIDER_ERROR,
        SKIPPED
    }

    public record ClerkAnalysisResult(
            ClerkIntakeForm form,
            AiStatus aiStatus,
            String aiBannerMessage,
            Double aiConfidence,
            PolicyScreeningResult screening,
            RateComparisonResult comparison,
            List<String> missingFields,
            String comparisonError,
            List<String> extractionNotes,
            boolean requiresClerkVerification,
            boolean suggestManualReview
    ) {
        public boolean contentsDeclared() {
            return form != null
                    && form.getContentsDescription() != null
                    && !form.getContentsDescription().isBlank();
        }
    }
}
