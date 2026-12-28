package com.shiprule.rules;

import com.shiprule.audit.AuditEventPublisher;
import com.shiprule.audit.AuditEventType;
import com.shiprule.audit.payload.RuleState;
import com.shiprule.audit.payload.RuleUpdatedPayload;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import jakarta.persistence.OptimisticLockException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Service
public class RateRuleService {

    private final RateRuleRepository rateRuleRepository;
    private final AuditEventPublisher auditEventPublisher;
    private final Clock clock;

    public RateRuleService(
            RateRuleRepository rateRuleRepository,
            AuditEventPublisher auditEventPublisher,
            Clock clock
    ) {
        this.rateRuleRepository = rateRuleRepository;
        this.auditEventPublisher = auditEventPublisher;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<RateRule> listAll() {
        return rateRuleRepository.findAllByOrderByServiceCodeAsc();
    }

    @Transactional
    public RuleUpdateResult updateRuleWithChangeStatus(Long id, RateRuleForm form) {
        if (form.getActive() == null) {
            throw new DomainException(ErrorCode.INVALID_REQUEST, "Service active state is required.");
        }

        RateRule rule = rateRuleRepository.findById(id)
                .orElseThrow(() -> new DomainException(
                        ErrorCode.SERVICE_NOT_FOUND,
                        "Rate rule with id " + id + " was not found."
                ));

        Long currentVersion = rule.getVersion();
        if (!Objects.equals(currentVersion, form.getVersion())) {
            throw new DomainException(
                    ErrorCode.STALE_VERSION,
                    "Rate rule '" + rule.getServiceCode()
                            + "' was modified by another operator (expected version "
                            + form.getVersion() + ", current version " + currentVersion
                            + "). Reload the page and retry."
            );
        }

        RuleState previousState = snapshotState(rule);

        boolean nextAirEligibility = form.getRequiresAirEligibility() != null
                ? form.getRequiresAirEligibility()
                : rule.isRequiresAirEligibility();
        boolean nextDimEnabled = form.getDimensionalEnabled() != null
                ? form.getDimensionalEnabled()
                : rule.isDimensionalEnabled();
        int nextDimDivisor = form.getDimensionalDivisor() != null
                ? form.getDimensionalDivisor()
                : rule.getDimensionalDivisor();
        int nextDimThreshold = form.getDimensionalThresholdCubicIn() != null
                ? form.getDimensionalThresholdCubicIn()
                : rule.getDimensionalThresholdCubicIn();

        RuleState proposedState = new RuleState(
                form.getBaseRateCents(),
                form.getPerOunceCents(),
                form.getPerZoneCents(),
                form.getMaxWeightOz(),
                form.getActive(),
                nextAirEligibility,
                nextDimEnabled,
                nextDimDivisor,
                nextDimThreshold
        );

        // No-op detection: avoid bumping @Version, invalidating clerk previews, or emitting noisy audit events.
        if (previousState.equals(proposedState)) {
            return new RuleUpdateResult(rule, false);
        }

        rule.setBaseRateCents(proposedState.baseRateCents());
        rule.setPerOunceCents(proposedState.perOunceCents());
        rule.setPerZoneCents(proposedState.perZoneCents());
        rule.setMaxWeightOz(proposedState.maxWeightOz());
        rule.setActive(proposedState.active());
        rule.setRequiresAirEligibility(proposedState.requiresAirEligibility());
        rule.setDimensionalEnabled(proposedState.dimensionalEnabled());
        rule.setDimensionalDivisor(proposedState.dimensionalDivisor());
        rule.setDimensionalThresholdCubicIn(proposedState.dimensionalThresholdCubicIn());
        rule.setUpdatedAt(Instant.now(clock));

        RateRule saved;
        try {
            saved = rateRuleRepository.saveAndFlush(rule);
        } catch (ObjectOptimisticLockingFailureException | OptimisticLockException ex) {
            throw new DomainException(
                    ErrorCode.STALE_VERSION,
                    "Rate rule '" + rule.getServiceCode()
                            + "' was concurrently modified by another operator. Reload and retry.",
                    ex
            );
        }

        RuleUpdatedPayload auditPayload = new RuleUpdatedPayload(
                saved.getId(),
                saved.getServiceCode(),
                currentVersion,
                saved.getVersion(),
                previousState,
                snapshotState(saved)
        );

        auditEventPublisher.enqueue(AuditEventType.RULE_UPDATED, saved.getServiceCode(), auditPayload);
        return new RuleUpdateResult(saved, true);
    }

    @Transactional
    public RateRule updateRule(Long id, RateRuleForm form) {
        return updateRuleWithChangeStatus(id, form).rule();
    }

    private RuleState snapshotState(RateRule rule) {
        return new RuleState(
                rule.getBaseRateCents(),
                rule.getPerOunceCents(),
                rule.getPerZoneCents(),
                rule.getMaxWeightOz(),
                rule.isActive(),
                rule.isRequiresAirEligibility(),
                rule.isDimensionalEnabled(),
                rule.getDimensionalDivisor(),
                rule.getDimensionalThresholdCubicIn()
        );
    }

    public record RuleUpdateResult(RateRule rule, boolean changed) {
    }
}
