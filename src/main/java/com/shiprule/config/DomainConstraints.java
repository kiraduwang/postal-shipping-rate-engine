package com.shiprule.config;

import java.util.regex.Pattern;

/**
 * Centralized, focused domain invariants shared across intake, pricing, validation, and administration.
 */
public final class DomainConstraints {

    public static final int MAX_WEIGHT_OZ = 16_000;
    public static final int MAX_DIMENSION_IN = 108;
    public static final int MAX_ADMIN_PAGE = 1_000;
    public static final Pattern ZIP_PATTERN = Pattern.compile("^[0-9]{5}(-[0-9]{4})?$");

    private DomainConstraints() {
    }

    public static boolean isValidZip(String candidate) {
        return candidate != null && ZIP_PATTERN.matcher(candidate.trim()).matches();
    }

    public static Double validConfidenceOrNull(Double candidate) {
        if (candidate == null || !Double.isFinite(candidate) || candidate < 0.0 || candidate > 1.0) {
            return null;
        }
        return candidate;
    }
}
