package com.shiprule.pricing;

import java.util.UUID;

public record QuoteResponse(
        UUID quoteId,
        String serviceCode,
        int weightOz,
        int postalZone,
        long baseRateCents,
        long weightChargeCents,
        long zoneSurchargeCents,
        long totalCents,
        String currency,
        long ruleVersion
) {
}
