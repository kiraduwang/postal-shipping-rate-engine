package com.shiprule.rules;

import com.shiprule.audit.AuditEventPublisher;
import com.shiprule.audit.AuditEventType;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import jakarta.persistence.OptimisticLockException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class RateRuleService {

    private final RateRuleRepository rateRuleRepository;
    private final AuditEventPublisher auditEventPublisher;

    public RateRuleService(RateRuleRepository rateRuleRepository, AuditEventPublisher auditEventPublisher) {
        this.rateRuleRepository = rateRuleRepository;
        this.auditEventPublisher = auditEventPublisher;
    }

    @Transactional(readOnly = true)
    public List<RateRule> listAll() {
        return rateRuleRepository.findAllByOrderByServiceCodeAsc();
    }

    @Transactional
    public RateRule updateRule(Long id, RateRuleForm form) {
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

        Map<String, Object> previousState = snapshotState(rule);

        rule.setBaseRateCents(form.getBaseRateCents());
        rule.setPerOunceCents(form.getPerOunceCents());
        rule.setPerZoneCents(form.getPerZoneCents());
        rule.setMaxWeightOz(form.getMaxWeightOz());
        rule.setActive(form.isActive());
        rule.setUpdatedAt(Instant.now());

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

        Map<String, Object> auditPayload = new LinkedHashMap<>();
        auditPayload.put("ruleId", saved.getId());
        auditPayload.put("serviceCode", saved.getServiceCode());
        auditPayload.put("previousVersion", currentVersion);
        auditPayload.put("newVersion", saved.getVersion());
        auditPayload.put("before", previousState);
        auditPayload.put("after", snapshotState(saved));

        auditEventPublisher.enqueue(AuditEventType.RULE_UPDATED, saved.getServiceCode(), auditPayload);
        return saved;
    }

    private Map<String, Object> snapshotState(RateRule rule) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("baseRateCents", rule.getBaseRateCents());
        state.put("perOunceCents", rule.getPerOunceCents());
        state.put("perZoneCents", rule.getPerZoneCents());
        state.put("maxWeightOz", rule.getMaxWeightOz());
        state.put("active", rule.isActive());
        return state;
    }
}
