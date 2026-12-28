package com.shiprule.pricing;

public record RateSnapshot(
        long id,
        String serviceCode,
        String displayName,
        int baseRateCents,
        int perOunceCents,
        int perZoneCents,
        int maxWeightOz,
        boolean active,
        boolean requiresAirEligibility,
        boolean dimensionalEnabled,
        int dimensionalDivisor,
        int dimensionalThresholdCubicIn,
        long version
) {
    /**
     * Convenience constructor with default dimensional-weight disabled (used by legacy unit tests).
     */
    public RateSnapshot(
            long id,
            String serviceCode,
            String displayName,
            int baseRateCents,
            int perOunceCents,
            int perZoneCents,
            int maxWeightOz,
            boolean active,
            boolean requiresAirEligibility,
            long version
    ) {
        this(id, serviceCode, displayName, baseRateCents, perOunceCents, perZoneCents,
                maxWeightOz, active, requiresAirEligibility, false, 166, 1728, version);
    }
}
