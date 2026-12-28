package com.shiprule.policy;

import java.io.Serializable;
import java.util.List;

public record PolicyScreeningResult(
        List<PolicyFinding> findings,
        boolean prohibited,
        boolean surfaceOnly,
        boolean requiresConfirmation,
        boolean requiresManualReview
) implements Serializable {
    public PolicyScreeningResult {
        findings = findings == null ? List.of() : List.copyOf(findings);
    }

    public static PolicyScreeningResult fromFindings(List<PolicyFinding> findings) {
        List<PolicyFinding> safeFindings = findings == null ? List.of() : List.copyOf(findings);
        boolean prohibited = safeFindings.stream().anyMatch(f -> f.severity() == PolicySeverity.PROHIBITED);
        boolean surfaceOnly = safeFindings.stream().anyMatch(f -> f.severity() == PolicySeverity.SURFACE_ONLY);
        boolean requiresManualReview = safeFindings.stream().anyMatch(f -> f.severity() == PolicySeverity.REVIEW_REQUIRED);
        boolean requiresConfirmation = !prohibited && !requiresManualReview && surfaceOnly;
        return new PolicyScreeningResult(
                safeFindings,
                prohibited,
                surfaceOnly,
                requiresConfirmation,
                requiresManualReview
        );
    }

    public static PolicyScreeningResult clear() {
        return fromFindings(List.of());
    }
}
