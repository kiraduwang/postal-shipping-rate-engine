package com.shiprule.pricing;

import com.shiprule.policy.ScreeningStatus;

import java.io.Serializable;
import java.util.List;

public record RateComparisonResult(
        String originZip,
        String destinationZip,
        int weightOz,
        PackageDimensions dimensions,
        int postalZone,
        String currency,
        ScreeningStatus screeningStatus,
        List<RateComparisonOption> options
) implements Serializable {
    public RateComparisonResult {
        options = options == null ? List.of() : List.copyOf(options);
    }
}
