package com.shiprule.policy;

import java.io.Serializable;

public record PolicyFinding(
        PolicyCategory category,
        PolicySeverity severity,
        String ruleCode,
        String message
) implements Serializable {
}
