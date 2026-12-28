package com.shiprule.policy;

import com.shiprule.pricing.EligibilityStatus;
import com.shiprule.pricing.RateSnapshot;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class ServiceEligibilityEvaluator {

    public Evaluation evaluate(RateSnapshot rule, int weightOz, PolicyScreeningResult screening) {
        if (screening == null) {
            throw new IllegalArgumentException("PolicyScreeningResult must not be null.");
        }
        List<String> reasons = new ArrayList<>();
        PolicyScreeningResult effectiveScreening = screening;

        if (!rule.active()) {
            reasons.add("Service '" + rule.serviceCode() + "' is currently inactive.");
            return new Evaluation(EligibilityStatus.INELIGIBLE, reasons);
        }

        if (weightOz > rule.maxWeightOz()) {
            reasons.add("Package weight (" + weightOz + " oz) exceeds maximum " + rule.maxWeightOz() + " oz.");
            return new Evaluation(EligibilityStatus.INELIGIBLE, reasons);
        }

        if (effectiveScreening.prohibited()) {
            effectiveScreening.findings().stream()
                    .filter(f -> f.severity() == PolicySeverity.PROHIBITED)
                    .map(PolicyFinding::message)
                    .forEach(reasons::add);
            return new Evaluation(EligibilityStatus.RESTRICTED, reasons);
        }

        if (effectiveScreening.requiresManualReview()) {
            effectiveScreening.findings().stream()
                    .filter(f -> f.severity() == PolicySeverity.REVIEW_REQUIRED)
                    .map(PolicyFinding::message)
                    .forEach(reasons::add);
            return new Evaluation(EligibilityStatus.RESTRICTED, reasons);
        }

        if (effectiveScreening.surfaceOnly() && rule.requiresAirEligibility()) {
            reasons.add("Restricted: service requires air-eligible contents; surface-only items must travel via Ground Advantage.");
            return new Evaluation(EligibilityStatus.RESTRICTED, reasons);
        }

        if (effectiveScreening.surfaceOnly() && !rule.requiresAirEligibility()) {
            reasons.add("Surface handling confirmation required before issuing quote.");
            return new Evaluation(EligibilityStatus.CONFIRMATION_REQUIRED, reasons);
        }

        effectiveScreening.findings().stream()
                .filter(f -> f.severity() == PolicySeverity.ADVISORY)
                .map(PolicyFinding::message)
                .forEach(reasons::add);
        return new Evaluation(EligibilityStatus.ELIGIBLE, reasons);
    }

    public record Evaluation(EligibilityStatus status, List<String> reasons) {
        public Evaluation {
            reasons = reasons == null ? List.of() : List.copyOf(reasons);
        }
    }
}
