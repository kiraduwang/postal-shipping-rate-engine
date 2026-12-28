package com.shiprule.rules;

import com.shiprule.audit.AuditEventPublisher;
import com.shiprule.audit.AuditEventType;
import com.shiprule.audit.payload.RuleUpdatedPayload;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.pricing.BillableWeightCalculator;
import com.shiprule.pricing.RateCalculator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RateRuleServiceTest {

    @Mock
    private RateRuleRepository rateRuleRepository;

    @Mock
    private AuditEventPublisher auditEventPublisher;

    private RateRuleService rateRuleService;
    private RateRuleSimulationService simulationService;

    @BeforeEach
    void setUp() {
        rateRuleService = new RateRuleService(rateRuleRepository, auditEventPublisher, Clock.systemUTC());
        simulationService = new RateRuleSimulationService(
                rateRuleRepository,
                new BillableWeightCalculator(),
                new RateCalculator()
        );
    }

    @Test
    void rejectsStaleVersionAndMissingActiveFlagWithoutModifyingRule() {
        RateRule existing = buildRule(1L, "GROUND_ADVANTAGE", 500, 2L);
        when(rateRuleRepository.findById(1L)).thenReturn(Optional.of(existing));

        RateRuleForm staleForm = formFor(600, 25, 50, 1120, true, false, 1L);
        assertThatThrownBy(() -> rateRuleService.updateRule(1L, staleForm))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.STALE_VERSION);

        RateRuleForm missingActive = formFor(600, 25, 50, 1120, null, false, 2L);
        assertThatThrownBy(() -> rateRuleService.updateRule(1L, missingActive))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        verify(rateRuleRepository, never()).saveAndFlush(any());
        verify(auditEventPublisher, never()).enqueue(any(), any(), any());
    }

    @Test
    void skipsNoOpUpdateWithoutBumpingVersionOrEmittingAudit() {
        RateRule existing = buildRule(1L, "GROUND_ADVANTAGE", 500, 2L);
        when(rateRuleRepository.findById(1L)).thenReturn(Optional.of(existing));

        RateRuleForm identical = formFor(500, 25, 50, 1120, true, false, 2L);
        RateRuleService.RuleUpdateResult result = rateRuleService.updateRuleWithChangeStatus(1L, identical);

        assertThat(result.changed()).isFalse();
        assertThat(result.rule().getVersion()).isEqualTo(2L);
        verify(rateRuleRepository, never()).saveAndFlush(any());
        verify(auditEventPublisher, never()).enqueue(any(), any(), any());
    }

    @Test
    void updatesRuleIncludingAirEligibilityAndRecordsExactBeforeAfterTypedAuditDiff() {
        RateRule existing = buildRule(1L, "GROUND_ADVANTAGE", 500, 0L);
        when(rateRuleRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(rateRuleRepository.saveAndFlush(any(RateRule.class))).thenAnswer(invocation -> {
            RateRule saved = invocation.getArgument(0);
            saved.setVersion(1L);
            return saved;
        });

        RateRuleForm form = formFor(650, 30, 60, 1120, true, true, 0L);

        RateRule updated = rateRuleService.updateRule(1L, form);
        assertThat(updated.getBaseRateCents()).isEqualTo(650);
        assertThat(updated.isRequiresAirEligibility()).isTrue();
        assertThat(updated.getVersion()).isEqualTo(1L);

        ArgumentCaptor<RuleUpdatedPayload> payloadCaptor = ArgumentCaptor.forClass(RuleUpdatedPayload.class);
        verify(auditEventPublisher).enqueue(eq(AuditEventType.RULE_UPDATED), eq("GROUND_ADVANTAGE"), payloadCaptor.capture());

        RuleUpdatedPayload payload = payloadCaptor.getValue();
        assertThat(payload.previousVersion()).isEqualTo(0L);
        assertThat(payload.newVersion()).isEqualTo(1L);
        assertThat(payload.before().baseRateCents()).isEqualTo(500);
        assertThat(payload.before().requiresAirEligibility()).isFalse();
        assertThat(payload.after().baseRateCents()).isEqualTo(650);
        assertThat(payload.after().requiresAirEligibility()).isTrue();
    }

    @Test
    void simulatesWhatIfPriceDeltasAndPolicyImpactWithZeroWrites() {
        RateRule existing = buildRule(1L, "GROUND_ADVANTAGE", 500, 0L);
        when(rateRuleRepository.findById(1L)).thenReturn(Optional.of(existing));

        RateRuleForm proposed = formFor(550, 25, 50, 1120, true, true, 0L);
        RateRuleSimulationService.SimulationResult sim = simulationService.simulate(1L, proposed);

        assertThat(sim.hasAnyChange()).isTrue();
        assertThat(sim.policyImpact()).contains("RESTRICTED");
        assertThat(sim.scenarios()).hasSize(4);
        // Every benchmark parcel increases by exactly +50 cents from baseRate +50
        assertThat(sim.scenarios()).allSatisfy(sc -> assertThat(sc.deltaCents()).isEqualTo(50L));
        verify(rateRuleRepository, never()).saveAndFlush(any());
        verify(auditEventPublisher, never()).enqueue(any(), any(), any());

        // No-op simulation reports no changes cleanly (L2)
        RateRuleForm unchanged = formFor(500, 25, 50, 1120, true, false, 0L);
        RateRuleSimulationService.SimulationResult noopSim = simulationService.simulate(1L, unchanged);
        assertThat(noopSim.hasAnyChange()).isFalse();
        assertThat(noopSim.policyImpact()).contains("No pricing or policy changes proposed");
    }

    private RateRule buildRule(Long id, String code, int baseRateCents, Long version) {
        RateRule rule = new RateRule();
        rule.setId(id);
        rule.setServiceCode(code);
        rule.setDisplayName(code);
        rule.setBaseRateCents(baseRateCents);
        rule.setPerOunceCents(25);
        rule.setPerZoneCents(50);
        rule.setMaxWeightOz(1120);
        rule.setActive(true);
        rule.setRequiresAirEligibility(false);
        rule.setDimensionalEnabled(true);
        rule.setDimensionalDivisor(166);
        rule.setDimensionalThresholdCubicIn(1728);
        rule.setVersion(version);
        rule.setUpdatedAt(Instant.now());
        return rule;
    }

    private RateRuleForm formFor(
            int base, int perOz, int perZone, int maxWeight, Boolean active, Boolean airEligible, Long version
    ) {
        RateRuleForm form = new RateRuleForm();
        form.setBaseRateCents(base);
        form.setPerOunceCents(perOz);
        form.setPerZoneCents(perZone);
        form.setMaxWeightOz(maxWeight);
        form.setActive(active);
        form.setRequiresAirEligibility(airEligible);
        form.setDimensionalEnabled(true);
        form.setDimensionalDivisor(166);
        form.setDimensionalThresholdCubicIn(1728);
        form.setVersion(version);
        return form;
    }
}
