package com.shiprule.policy;

import com.shiprule.pricing.EligibilityStatus;
import com.shiprule.pricing.RateSnapshot;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Evaluates a service's eligibility against weight bounds and deterministic policy findings,
 * collecting all applicable reasons while deriving final status via strict precedence.
 */
@Component
public class ServiceEligibilityEvaluator {

    public Evaluation evaluate(RateSnapshot rule, int billableWeightOz, PolicyScreeningResult screening) {
        if (rule == null) {
            throw new IllegalArgumentException("RateSnapshot must not be null.");
        }
        if (screening == null) {
            throw new IllegalArgumentException("PolicyScreeningResult must not be null.");
        }

        List<String> reasons = new ArrayList<>();
        boolean inactive = !rule.active();
        boolean overweight = billableWeightOz > rule.maxWeightOz();

        if (inactive) {
            reasons.add("Service '" + rule.serviceCode() + "' is currently inactive.");
        }
        if (overweight) {
            reasons.add("Billable weight (" + billableWeightOz + " oz) exceeds maximum " + rule.maxWeightOz() + " oz.");
        }

        boolean restrictedByPolicy = false;
        boolean confirmationRequired = false;

        if (screening.prohibited()) {
            restrictedByPolicy = true;
            screening.findings().stream()
                    .filter(f -> f.severity() == PolicySeverity.PROHIBITED)
                    .map(PolicyFinding::message)
                    .forEach(reasons::add);
        } else if (screening.requiresManualReview()) {
            restrictedByPolicy = true;
            screening.findings().stream()
                    .filter(f -> f.severity() == PolicySeverity.REVIEW_REQUIRED)
                    .map(PolicyFinding::message)
                    .forEach(reasons::add);
        } else if (screening.surfaceOnly()) {
            if (rule.requiresAirEligibility()) {
                restrictedByPolicy = true;
                reasons.add("Restricted: this service requires air-eligible contents; select an eligible surface service.");
            } else {
                confirmationRequired = true;
                reasons.add("Surface handling confirmation is required before issuing a quote.");
            }
        }

        screening.findings().stream()
                .filter(f -> f.severity() == PolicySeverity.ADVISORY)
                .map(PolicyFinding::message)
                .forEach(reasons::add);

        EligibilityStatus status;
        if (inactive || overweight) {
            status = EligibilityStatus.INELIGIBLE;
        } else if (restrictedByPolicy) {
            status = EligibilityStatus.RESTRICTED;
        } else if (confirmationRequired) {
            status = EligibilityStatus.CONFIRMATION_REQUIRED;
        } else {
            status = EligibilityStatus.ELIGIBLE;
        }

        return new Evaluation(status, reasons);
    }

    public record Evaluation(EligibilityStatus status, List<String> reasons) {
        public Evaluation {
            reasons = reasons == null ? List.of() : List.copyOf(reasons);
        }
    }
}
