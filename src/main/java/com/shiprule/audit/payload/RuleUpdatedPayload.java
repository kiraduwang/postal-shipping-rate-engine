package com.shiprule.audit.payload;

public record RuleUpdatedPayload(
        Long ruleId,
        String serviceCode,
        Long previousVersion,
        Long newVersion,
        RuleState before,
        RuleState after
) {
}
