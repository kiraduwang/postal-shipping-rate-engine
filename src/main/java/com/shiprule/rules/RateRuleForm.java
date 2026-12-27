package com.shiprule.rules;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public class RateRuleForm {

    @NotNull(message = "Base rate is required")
    @Min(value = 0, message = "Base rate must be nonnegative")
    @Max(value = 10_000_000, message = "Base rate exceeds maximum allowed value")
    private Integer baseRateCents;

    @NotNull(message = "Per-ounce rate is required")
    @Min(value = 0, message = "Per-ounce rate must be nonnegative")
    @Max(value = 1_000_000, message = "Per-ounce rate exceeds maximum allowed value")
    private Integer perOunceCents;

    @NotNull(message = "Per-zone surcharge is required")
    @Min(value = 0, message = "Per-zone surcharge must be nonnegative")
    @Max(value = 1_000_000, message = "Per-zone surcharge exceeds maximum allowed value")
    private Integer perZoneCents;

    @NotNull(message = "Maximum weight is required")
    @Min(value = 1, message = "Maximum weight must be at least 1 ounce")
    @Max(value = 16_000, message = "Maximum weight exceeds supported bounds")
    private Integer maxWeightOz;

    private boolean active;

    @NotNull(message = "Version is required for optimistic locking")
    private Long version;

    public Integer getBaseRateCents() {
        return baseRateCents;
    }

    public void setBaseRateCents(Integer baseRateCents) {
        this.baseRateCents = baseRateCents;
    }

    public Integer getPerOunceCents() {
        return perOunceCents;
    }

    public void setPerOunceCents(Integer perOunceCents) {
        this.perOunceCents = perOunceCents;
    }

    public Integer getPerZoneCents() {
        return perZoneCents;
    }

    public void setPerZoneCents(Integer perZoneCents) {
        this.perZoneCents = perZoneCents;
    }

    public Integer getMaxWeightOz() {
        return maxWeightOz;
    }

    public void setMaxWeightOz(Integer maxWeightOz) {
        this.maxWeightOz = maxWeightOz;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }
}
