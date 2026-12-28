package com.shiprule.pricing;

import java.util.List;

public record RateComparisonOption(
        String serviceCode,
        String displayName,
        long ruleVersion,
        boolean requiresAirEligibility,
        EligibilityStatus status,
        List<String> reasons,
        RateCalculator.PricingBreakdown breakdown
) {
    public RateComparisonOption {
        reasons = reasons == null ? List.of() : List.copyOf(reasons);
    }

    public boolean isIssuable() {
        return status == EligibilityStatus.ELIGIBLE || status == EligibilityStatus.CONFIRMATION_REQUIRED;
    }
}
