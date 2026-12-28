package com.shiprule.rules;

import com.shiprule.config.DomainConstraints;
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
    @Max(value = DomainConstraints.MAX_WEIGHT_OZ, message = "Maximum weight exceeds supported bounds")
    private Integer maxWeightOz;

    @NotNull(message = "Service active state is required")
    private Boolean active;

    private Boolean requiresAirEligibility;

    private Boolean dimensionalEnabled;

    @Min(value = 1, message = "Dimensional divisor must be at least 1")
    @Max(value = 10_000, message = "Dimensional divisor exceeds maximum allowed value")
    private Integer dimensionalDivisor;

    @Min(value = 0, message = "Dimensional volume threshold must be nonnegative")
    @Max(value = 1_000_000, message = "Dimensional volume threshold exceeds maximum allowed value")
    private Integer dimensionalThresholdCubicIn;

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

    public Boolean getActive() {
        return active;
    }

    public boolean isActive() {
        return Boolean.TRUE.equals(active);
    }

    public void setActive(Boolean active) {
        this.active = active;
    }

    public Boolean getRequiresAirEligibility() {
        return requiresAirEligibility;
    }

    public void setRequiresAirEligibility(Boolean requiresAirEligibility) {
        this.requiresAirEligibility = requiresAirEligibility;
    }

    public Boolean getDimensionalEnabled() {
        return dimensionalEnabled;
    }

    public void setDimensionalEnabled(Boolean dimensionalEnabled) {
        this.dimensionalEnabled = dimensionalEnabled;
    }

    public Integer getDimensionalDivisor() {
        return dimensionalDivisor;
    }

    public void setDimensionalDivisor(Integer dimensionalDivisor) {
        this.dimensionalDivisor = dimensionalDivisor;
    }

    public Integer getDimensionalThresholdCubicIn() {
        return dimensionalThresholdCubicIn;
    }

    public void setDimensionalThresholdCubicIn(Integer dimensionalThresholdCubicIn) {
        this.dimensionalThresholdCubicIn = dimensionalThresholdCubicIn;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }
}
