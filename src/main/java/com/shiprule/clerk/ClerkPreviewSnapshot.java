package com.shiprule.clerk;

import com.shiprule.policy.PolicyScreeningResult;
import com.shiprule.pricing.PackageDimensions;
import com.shiprule.pricing.RateComparisonResult;

import java.io.Serializable;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Immutable server-owned analysis and rate-comparison snapshot stored in the clerk's HttpSession.
 * Preserves the exact previewed comparison, screening, AI banner, and notes so recoverable errors
 * restore 100% consistent UI state matching the token (zero rate drift or lost context).
 */
public record ClerkPreviewSnapshot(
        String token,
        String rawIntakeText,
        String originZip,
        String destinationZip,
        Integer weightOz,
        PackageDimensions dimensions,
        Integer postalZone,
        String contentsDescription,
        boolean requiresClerkVerification,
        Double aiConfidence,
        ClerkIntakeService.AiStatus aiStatus,
        String aiBannerMessage,
        PolicyScreeningResult screening,
        RateComparisonResult comparison,
        List<String> missingFields,
        String comparisonError,
        List<String> extractionNotes,
        boolean suggestManualReview,
        Map<String, PreviewedRate> previewedRates,
        String activeSample,
        Instant expiresAt
) implements Serializable {

    public ClerkPreviewSnapshot {
        missingFields = missingFields == null ? List.of() : List.copyOf(missingFields);
        extractionNotes = extractionNotes == null ? List.of() : List.copyOf(extractionNotes);
        previewedRates = previewedRates == null ? Map.of() : Map.copyOf(previewedRates);
    }

    public boolean isExpired(Instant now) {
        return expiresAt == null || !now.isBefore(expiresAt);
    }

    public boolean hasRateComparison() {
        return postalZone != null && !previewedRates.isEmpty();
    }

    public boolean samplePreset() {
        return activeSample != null && !activeSample.isBlank();
    }

    public ClerkIntakeForm toForm() {
        ClerkIntakeForm form = new ClerkIntakeForm();
        form.setRawIntakeText(rawIntakeText);
        form.setOriginZip(originZip);
        form.setDestinationZip(destinationZip);
        form.setWeightOz(weightOz);
        if (dimensions != null) {
            form.setLengthIn(dimensions.lengthIn());
            form.setWidthIn(dimensions.widthIn());
            form.setHeightIn(dimensions.heightIn());
        }
        form.setContentsDescription(contentsDescription);
        form.setPendingVerification(requiresClerkVerification);
        return form;
    }

    public ClerkIntakeService.ClerkAnalysisResult toPreservedAnalysisResult() {
        return new ClerkIntakeService.ClerkAnalysisResult(
                toForm(),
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

    public record PreviewedRate(
            long ruleVersion,
            int billableWeightOz,
            Integer dimensionalWeightOz,
            boolean dimensionalPricingApplied,
            long totalCents
    ) implements Serializable {
    }
}
