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
        long version
) {
}
