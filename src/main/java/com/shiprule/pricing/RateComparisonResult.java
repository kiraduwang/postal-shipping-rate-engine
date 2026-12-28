package com.shiprule.pricing;

import java.util.List;

public record RateComparisonResult(
        String originZip,
        String destinationZip,
        int weightOz,
        int postalZone,
        String currency,
        List<RateComparisonOption> options
) {
    public RateComparisonResult {
        options = options == null ? List.of() : List.copyOf(options);
    }
}
