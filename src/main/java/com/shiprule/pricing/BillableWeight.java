package com.shiprule.pricing;

import java.io.Serializable;

/**
 * Result of actual vs dimensional billable-weight evaluation.
 */
public record BillableWeight(
        int actualWeightOz,
        Long cubicInches,
        Integer dimensionalWeightOz,
        int billableWeightOz,
        boolean dimensionalPricingApplied
) implements Serializable {
}
