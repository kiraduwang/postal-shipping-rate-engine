package com.shiprule.rules;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

@Entity
@Table(name = "rate_rules")
public class RateRule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "service_code", nullable = false, unique = true, length = 64)
    private String serviceCode;

    @Column(name = "display_name", nullable = false, length = 128)
    private String displayName;

    @Column(name = "base_rate_cents", nullable = false)
    private int baseRateCents;

    @Column(name = "per_ounce_cents", nullable = false)
    private int perOunceCents;

    @Column(name = "per_zone_cents", nullable = false)
    private int perZoneCents;

    @Column(name = "max_weight_oz", nullable = false)
    private int maxWeightOz;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "requires_air_eligibility", nullable = false)
    private boolean requiresAirEligibility = true;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getServiceCode() {
        return serviceCode;
    }

    public void setServiceCode(String serviceCode) {
        this.serviceCode = serviceCode;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public int getBaseRateCents() {
        return baseRateCents;
    }

    public void setBaseRateCents(int baseRateCents) {
        this.baseRateCents = baseRateCents;
    }

    public int getPerOunceCents() {
        return perOunceCents;
    }

    public void setPerOunceCents(int perOunceCents) {
        this.perOunceCents = perOunceCents;
    }

    public int getPerZoneCents() {
        return perZoneCents;
    }

    public void setPerZoneCents(int perZoneCents) {
        this.perZoneCents = perZoneCents;
    }

    public int getMaxWeightOz() {
        return maxWeightOz;
    }

    public void setMaxWeightOz(int maxWeightOz) {
        this.maxWeightOz = maxWeightOz;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public boolean isRequiresAirEligibility() {
        return requiresAirEligibility;
    }

    public void setRequiresAirEligibility(boolean requiresAirEligibility) {
        this.requiresAirEligibility = requiresAirEligibility;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
