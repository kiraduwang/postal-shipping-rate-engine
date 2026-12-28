package com.shiprule.policy;

import java.io.Serializable;
import java.util.List;

/**
 * Immutable deterministic policy screening outcome with derived state invariants.
 */
public record PolicyScreeningResult(
        ScreeningStatus status,
        List<PolicyFinding> findings
) implements Serializable {

    public PolicyScreeningResult {
        if (status == null) {
            throw new IllegalArgumentException("ScreeningStatus must not be null.");
        }
        findings = findings == null ? List.of() : List.copyOf(findings);
        if (status == ScreeningStatus.NOT_SCREENED && !findings.isEmpty()) {
            throw new IllegalArgumentException("NOT_SCREENED result cannot contain findings.");
        }
        if (status == ScreeningStatus.CLEAR && !findings.isEmpty()) {
            throw new IllegalArgumentException("CLEAR result cannot contain findings.");
        }
    }

    public static PolicyScreeningResult notScreened() {
        return new PolicyScreeningResult(ScreeningStatus.NOT_SCREENED, List.of());
    }

    public static PolicyScreeningResult clear() {
        return new PolicyScreeningResult(ScreeningStatus.CLEAR, List.of());
    }

    public static PolicyScreeningResult fromFindings(List<PolicyFinding> findings) {
        return fromFindings(true, findings);
    }

    public static PolicyScreeningResult fromFindings(boolean screenedInputPresent, List<PolicyFinding> findings) {
        List<PolicyFinding> safeFindings = findings == null ? List.of() : List.copyOf(findings);
        if (!screenedInputPresent && safeFindings.isEmpty()) {
            return notScreened();
        }
        if (safeFindings.isEmpty()) {
            return clear();
        }

        boolean hasProhibited = safeFindings.stream().anyMatch(f -> f.severity() == PolicySeverity.PROHIBITED);
        if (hasProhibited) {
            return new PolicyScreeningResult(ScreeningStatus.PROHIBITED, safeFindings);
        }
        boolean hasReview = safeFindings.stream().anyMatch(f -> f.severity() == PolicySeverity.REVIEW_REQUIRED);
        if (hasReview) {
            return new PolicyScreeningResult(ScreeningStatus.REVIEW_REQUIRED, safeFindings);
        }
        boolean hasSurface = safeFindings.stream().anyMatch(f -> f.severity() == PolicySeverity.SURFACE_ONLY);
        if (hasSurface) {
            return new PolicyScreeningResult(ScreeningStatus.SURFACE_ONLY, safeFindings);
        }
        return new PolicyScreeningResult(ScreeningStatus.ADVISORY, safeFindings);
    }

    public boolean screened() {
        return status != ScreeningStatus.NOT_SCREENED;
    }

    public boolean prohibited() {
        return status == ScreeningStatus.PROHIBITED;
    }

    public boolean requiresManualReview() {
        return status == ScreeningStatus.REVIEW_REQUIRED;
    }

    public boolean surfaceOnly() {
        return findings.stream().anyMatch(f -> f.severity() == PolicySeverity.SURFACE_ONLY);
    }

    public boolean requiresConfirmation() {
        return status == ScreeningStatus.SURFACE_ONLY;
    }

    public boolean hasAdvisories() {
        return findings.stream().anyMatch(f -> f.severity() == PolicySeverity.ADVISORY);
    }

    public List<String> ruleCodes() {
        return findings.stream().map(PolicyFinding::ruleCode).toList();
    }
}
