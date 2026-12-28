package com.shiprule.pricing;

import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import org.springframework.stereotype.Component;

import java.io.Serializable;

@Component
public class RateCalculator {

    public PricingBreakdown calculate(RateSnapshot rule, int weightOz, int postalZone) {
        if (weightOz <= 0) {
            throw new DomainException(ErrorCode.INVALID_REQUEST, "weightOz must be at least 1 ounce.");
        }
        if (postalZone < 1 || postalZone > 8) {
            throw new DomainException(ErrorCode.UNSUPPORTED_ROUTE, "Postal zone must be between 1 and 8.");
        }
        try {
            long baseRateCents = rule.baseRateCents();
            long weightChargeCents = Math.multiplyExact((long) weightOz, (long) rule.perOunceCents());
            long zoneSurchargeCents = Math.multiplyExact((long) (postalZone - 1), (long) rule.perZoneCents());
            long totalCents = Math.addExact(baseRateCents, Math.addExact(weightChargeCents, zoneSurchargeCents));
            return new PricingBreakdown(baseRateCents, weightChargeCents, zoneSurchargeCents, totalCents);
        } catch (ArithmeticException ex) {
            throw new DomainException(ErrorCode.RATE_OVERFLOW, "Calculated postage amount exceeds supported bounds.", ex);
        }
    }

    public record PricingBreakdown(
            long baseRateCents,
            long weightChargeCents,
            long zoneSurchargeCents,
            long totalCents
    ) implements Serializable {
    }
}
