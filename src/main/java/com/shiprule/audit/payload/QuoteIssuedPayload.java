package com.shiprule.audit.payload;

import java.util.List;

/**
 * Backward-compatible v1 audit payload for QUOTE_ISSUED events: retains legacy weightOz and
 * policyFlagCount fields alongside v2 dimensional-weight and policy-evidence fields.
 */
public record QuoteIssuedPayload(
        String quoteId,
        String serviceCode,
        long ruleVersion,
        int baseRateCents,
        int perOunceCents,
        int perZoneCents,
        boolean requiresAirEligibility,
        boolean dimensionalEnabled,
        int dimensionalDivisor,
        int dimensionalThresholdCubicIn,
        int weightOz,
        int actualWeightOz,
        Long cubicInches,
        Integer dimensionalWeightOz,
        int billableWeightOz,
        boolean dimensionalPricingApplied,
        String originZip3,
        String destinationZip3,
        int postalZone,
        long weightChargeCents,
        long zoneSurchargeCents,
        long totalCents,
        String currency,
        boolean policyScreened,
        String policyVersion,
        String screeningStatus,
        int policyFlagCount,
        List<String> policyRuleCodes,
        boolean surfaceHandlingConfirmed,
        boolean shipmentDetailsVerified
) {
    public QuoteIssuedPayload {
        policyRuleCodes = policyRuleCodes == null ? List.of() : List.copyOf(policyRuleCodes);
    }
}
