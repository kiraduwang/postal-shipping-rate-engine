package com.shiprule.pricing.rest;

import com.shiprule.policy.PolicyFinding;
import com.shiprule.policy.PolicyScreeningResult;
import com.shiprule.policy.ScreeningStatus;
import com.shiprule.pricing.EligibilityStatus;
import com.shiprule.pricing.RateComparisonOption;
import com.shiprule.pricing.RateComparisonResult;

import java.util.List;

public record RateComparisonResponse(
        String originZip,
        String destinationZip,
        int actualWeightOz,
        int postalZone,
        String currency,
        ScreeningStatus screeningStatus,
        List<PolicyFindingDto> findings,
        List<OptionDto> options
) {
    public static RateComparisonResponse from(RateComparisonResult result, PolicyScreeningResult screening) {
        List<PolicyFindingDto> findingDtos = screening.findings().stream()
                .map(PolicyFindingDto::from)
                .toList();
        List<OptionDto> optionDtos = result.options().stream()
                .map(OptionDto::from)
                .toList();
        return new RateComparisonResponse(
                result.originZip(),
                result.destinationZip(),
                result.weightOz(),
                result.postalZone(),
                result.currency(),
                result.screeningStatus(),
                findingDtos,
                optionDtos
        );
    }

    public record PolicyFindingDto(
            String category,
            String severity,
            String ruleCode,
            String message
    ) {
        public static PolicyFindingDto from(PolicyFinding finding) {
            return new PolicyFindingDto(
                    finding.category().name(),
                    finding.severity().name(),
                    finding.ruleCode(),
                    finding.message()
            );
        }
    }

    public record OptionDto(
            String serviceCode,
            String displayName,
            long ruleVersion,
            boolean requiresAirEligibility,
            boolean dimensionalEnabled,
            int billableWeightOz,
            Integer dimensionalWeightOz,
            boolean dimensionalPricingApplied,
            EligibilityStatus status,
            boolean issuable,
            List<String> reasons,
            Long baseRateCents,
            Long weightChargeCents,
            Long zoneSurchargeCents,
            Long totalCents
    ) {
        public static OptionDto from(RateComparisonOption opt) {
            return new OptionDto(
                    opt.serviceCode(),
                    opt.displayName(),
                    opt.ruleVersion(),
                    opt.requiresAirEligibility(),
                    opt.dimensionalEnabled(),
                    opt.billableWeight().billableWeightOz(),
                    opt.billableWeight().dimensionalWeightOz(),
                    opt.billableWeight().dimensionalPricingApplied(),
                    opt.status(),
                    opt.isIssuable(),
                    opt.reasons(),
                    opt.breakdown() != null ? opt.breakdown().baseRateCents() : null,
                    opt.breakdown() != null ? opt.breakdown().weightChargeCents() : null,
                    opt.breakdown() != null ? opt.breakdown().zoneSurchargeCents() : null,
                    opt.breakdown() != null ? opt.breakdown().totalCents() : null
            );
        }
    }
}
