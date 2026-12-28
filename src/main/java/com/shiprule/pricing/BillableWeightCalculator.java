package com.shiprule.pricing;

import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import org.springframework.stereotype.Component;

/**
 * Pure Java 21 dimensional-weight and billable-weight calculator using checked integer arithmetic.
 * Illustrative USPS-inspired demonstration policy: when enabled on a rate rule and cubic volume
 * exceeds dimensionalThresholdCubicIn (default 1,728 cu in / 1 cu ft), dimensional weight is
 * ceil(cubicInches / dimensionalDivisor) pounds * 16 oz; billable weight is max(actual, dim).
 */
@Component
public class BillableWeightCalculator {

    public BillableWeight calculate(int actualWeightOz, PackageDimensions dimensions, RateSnapshot rule) {
        if (actualWeightOz <= 0) {
            throw new DomainException(ErrorCode.INVALID_REQUEST, "weightOz must be at least 1 ounce.");
        }
        if (rule == null) {
            throw new IllegalArgumentException("RateSnapshot must not be null.");
        }
        if (dimensions == null) {
            return new BillableWeight(actualWeightOz, null, null, actualWeightOz, false);
        }

        try {
            long cubicInches = dimensions.cubicInches();
            if (!rule.dimensionalEnabled() || cubicInches <= rule.dimensionalThresholdCubicIn()) {
                return new BillableWeight(actualWeightOz, cubicInches, null, actualWeightOz, false);
            }
            if (rule.dimensionalDivisor() <= 0) {
                throw new DomainException(ErrorCode.INTERNAL_ERROR, "Configured dimensional divisor must be positive.");
            }
            long dimPounds = Math.ceilDiv(cubicInches, rule.dimensionalDivisor());
            int dimOz = Math.toIntExact(Math.multiplyExact(dimPounds, 16L));
            int billableOz = Math.max(actualWeightOz, dimOz);
            boolean applied = dimOz > actualWeightOz;
            return new BillableWeight(actualWeightOz, cubicInches, dimOz, billableOz, applied);
        } catch (ArithmeticException ex) {
            throw new DomainException(ErrorCode.RATE_OVERFLOW, "Dimensional weight calculation exceeds supported bounds.", ex);
        }
    }
}
