package com.shiprule.audit.payload;

public record RuleState(
        int baseRateCents,
        int perOunceCents,
        int perZoneCents,
        int maxWeightOz,
        boolean active,
        boolean requiresAirEligibility,
        boolean dimensionalEnabled,
        int dimensionalDivisor,
        int dimensionalThresholdCubicIn
) {
}
