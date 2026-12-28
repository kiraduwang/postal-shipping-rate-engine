package com.shiprule.clerk;

import java.io.Serializable;
import java.time.Instant;
import java.util.Map;

public record ClerkPreviewSnapshot(
        String token,
        String rawIntakeText,
        String originZip,
        String destinationZip,
        Integer weightOz,
        Integer postalZone,
        String contentsDescription,
        boolean requiresClerkVerification,
        Double aiConfidence,
        ClerkIntakeService.AiStatus aiStatus,
        Map<String, Long> previewedRuleVersions,
        Map<String, Long> previewedTotalsCents,
        Instant expiresAt
) implements Serializable {

    public ClerkPreviewSnapshot {
        previewedRuleVersions = previewedRuleVersions == null ? Map.of() : Map.copyOf(previewedRuleVersions);
        previewedTotalsCents = previewedTotalsCents == null ? Map.of() : Map.copyOf(previewedTotalsCents);
    }

    public boolean isExpired(Instant now) {
        return expiresAt == null || !now.isBefore(expiresAt);
    }

    public boolean hasRateComparison() {
        return postalZone != null && weightOz != null && !previewedRuleVersions.isEmpty();
    }
}
