package com.shiprule.clerk;

import com.shiprule.error.DomainException;
import com.shiprule.policy.PolicyScreener;
import com.shiprule.policy.PolicyScreeningResult;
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
import java.util.regex.Pattern;

/**
 * Side-effect-free intake analysis and deterministic rate comparison for the Smart Counter.
 * Never persists manual reviews or emits QUOTE_ISSUED events during preview/analysis.
 */
@Service
public class ClerkIntakeService {

    private static final Logger log = LoggerFactory.getLogger(ClerkIntakeService.class);
    private static final Pattern ZIP_PATTERN = Pattern.compile("^[0-9]{5}(-[0-9]{4})?$");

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
        String rawText = merged.getRawIntakeText().trim();

        AiStatus aiStatus;
        String aiBannerMessage;
        Double aiConfidence = null;
        boolean aiRecommendedReview = false;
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
                    applyDeterministicFallback(rawText, merged);
                } else {
                    aiConfidence = extraction.confidence();
                    mergeAiExtraction(extraction, merged, extractionNotes);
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
                applyDeterministicFallback(rawText, merged);
                aiBannerMessage = "AI provider unavailable. Deterministic policy screening and rate comparison ran locally—verify details or route to Manual Review.";
            } catch (Exception ex) {
                log.warn("Clerk AI extraction failed ({}); falling back to deterministic parser", ex.getClass().getSimpleName());
                aiStatus = AiStatus.PROVIDER_ERROR;
                aiRecommendedReview = true;
                applyDeterministicFallback(rawText, merged);
                aiBannerMessage = "AI provider error or timeout. Deterministic fallback ran locally—verify details or route to Manual Review.";
            }
        }

        return evaluateAndCompare(merged, aiStatus, aiBannerMessage, aiConfidence, aiRecommendedReview, extractionNotes);
    }

    public ClerkAnalysisResult compareOnly(ClerkIntakeForm submittedForm) {
        ClerkIntakeForm form = copyForm(submittedForm);
        return evaluateAndCompare(
                form,
                AiStatus.SKIPPED,
                "Deterministic policy screening and live rate comparison completed (no AI call made).",
                null,
                false,
                List.of()
        );
    }

    private ClerkAnalysisResult evaluateAndCompare(
            ClerkIntakeForm form,
            AiStatus aiStatus,
            String aiBannerMessage,
            Double aiConfidence,
            boolean aiRecommendedReview,
            List<String> extractionNotes
    ) {
        PolicyScreeningResult screening = policyScreener.screen(
                form.getRawIntakeText(),
                form.getContentsDescription()
        );

        List<String> missingFields = new ArrayList<>();
        if (!isValidZip(form.getOriginZip())) {
            missingFields.add("Origin ZIP (5-digit or ZIP+4)");
        }
        if (!isValidZip(form.getDestinationZip())) {
            missingFields.add("Destination ZIP (5-digit or ZIP+4)");
        }
        if (form.getWeightOz() == null || form.getWeightOz() <= 0) {
            missingFields.add("Weight (positive whole ounces)");
        }

        RateComparisonResult comparison = null;
        String comparisonError = null;
        if (missingFields.isEmpty()) {
            try {
                comparison = pricingService.compareRates(
                        form.getOriginZip(),
                        form.getDestinationZip(),
                        form.getWeightOz(),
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

        boolean requiresClerkVerification = aiStatus == AiStatus.LOW_CONFIDENCE
                || aiStatus == AiStatus.PROVIDER_ERROR;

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

    private void applyDeterministicFallback(String rawText, ClerkIntakeForm form) {
        DeterministicIntakeParser.ParsedFields parsed = deterministicParser.parse(rawText);
        if (form.getOriginZip().isBlank() && isValidZip(parsed.originZip())) {
            form.setOriginZip(parsed.originZip());
        }
        if (form.getDestinationZip().isBlank() && isValidZip(parsed.destinationZip())) {
            form.setDestinationZip(parsed.destinationZip());
        }
        if (form.getWeightOz() == null && parsed.weightOz() != null && parsed.weightOz() > 0 && parsed.weightOz() <= 16000) {
            form.setWeightOz(parsed.weightOz());
        }
        if (form.getContentsDescription().isBlank() && parsed.contentsDescription() != null && !parsed.contentsDescription().isBlank()) {
            form.setContentsDescription(parsed.contentsDescription());
        }
    }

    private void mergeAiExtraction(ClerkExtraction extraction, ClerkIntakeForm form, List<String> notes) {
        if (isValidZip(extraction.originZip())) {
            String candidate = extraction.originZip().trim();
            if (form.getOriginZip().isBlank()) {
                form.setOriginZip(candidate);
            } else if (!form.getOriginZip().equals(candidate)) {
                notes.add("Kept manual origin ZIP " + form.getOriginZip() + " (AI suggested " + candidate + ").");
            }
        }
        if (isValidZip(extraction.destinationZip())) {
            String candidate = extraction.destinationZip().trim();
            if (form.getDestinationZip().isBlank()) {
                form.setDestinationZip(candidate);
            } else if (!form.getDestinationZip().equals(candidate)) {
                notes.add("Kept manual destination ZIP " + form.getDestinationZip() + " (AI suggested " + candidate + ").");
            }
        }
        if (extraction.weightOz() != null && extraction.weightOz() > 0 && extraction.weightOz() <= 16000) {
            if (form.getWeightOz() == null) {
                form.setWeightOz(extraction.weightOz());
            } else if (!form.getWeightOz().equals(extraction.weightOz())) {
                notes.add("Kept manual weight " + form.getWeightOz() + " oz (AI suggested " + extraction.weightOz() + " oz).");
            }
        }
        if (extraction.contentsDescription() != null && !extraction.contentsDescription().isBlank()) {
            String candidate = extraction.contentsDescription().trim();
            if (candidate.length() > 1000) {
                candidate = candidate.substring(0, 1000);
            }
            if (form.getContentsDescription().isBlank()) {
                form.setContentsDescription(candidate);
            }
        }
    }

    private ClerkIntakeForm copyForm(ClerkIntakeForm source) {
        ClerkIntakeForm copy = new ClerkIntakeForm();
        if (source != null) {
            copy.setRawIntakeText(source.getRawIntakeText());
            copy.setOriginZip(source.getOriginZip());
            copy.setDestinationZip(source.getDestinationZip());
            copy.setWeightOz(source.getWeightOz());
            copy.setContentsDescription(source.getContentsDescription());
        }
        return copy;
    }

    private boolean isValidZip(String candidate) {
        return candidate != null && ZIP_PATTERN.matcher(candidate.trim()).matches();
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
    }
}
