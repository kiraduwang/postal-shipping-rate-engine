package com.shiprule.pricing;

import java.io.Serializable;
import java.util.List;

public record RateComparisonOption(
        String serviceCode,
        String displayName,
        long ruleVersion,
        boolean requiresAirEligibility,
        boolean dimensionalEnabled,
        BillableWeight billableWeight,
        EligibilityStatus status,
        List<String> reasons,
        RateCalculator.PricingBreakdown breakdown
) implements Serializable {
    public RateComparisonOption {
        reasons = reasons == null ? List.of() : List.copyOf(reasons);
    }

    public boolean isIssuable() {
        return status == EligibilityStatus.ELIGIBLE || status == EligibilityStatus.CONFIRMATION_REQUIRED;
    }
}
