package com.shiprule.rules;

import com.shiprule.audit.AuditEventPublisher;
import com.shiprule.audit.AuditEventType;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Map;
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

    @BeforeEach
    void setUp() {
        rateRuleService = new RateRuleService(rateRuleRepository, auditEventPublisher);
    }

    @Test
    void rejectsStaleVersionWithoutModifyingRuleOrPublishingAudit() {
        RateRule existing = buildRule(1L, "GROUND_ADVANTAGE", 500, 2L);
        when(rateRuleRepository.findById(1L)).thenReturn(Optional.of(existing));

        RateRuleForm staleForm = new RateRuleForm();
        staleForm.setBaseRateCents(600);
        staleForm.setPerOunceCents(25);
        staleForm.setPerZoneCents(50);
        staleForm.setMaxWeightOz(1120);
        staleForm.setActive(true);
        staleForm.setVersion(1L);

        assertThatThrownBy(() -> rateRuleService.updateRule(1L, staleForm))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.STALE_VERSION);

        verify(rateRuleRepository, never()).saveAndFlush(any());
        verify(auditEventPublisher, never()).enqueue(any(), any(), any());
    }

    @Test
    void updatesRuleAndRecordsBeforeAndAfterAuditDiff() {
        RateRule existing = buildRule(1L, "GROUND_ADVANTAGE", 500, 0L);
        when(rateRuleRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(rateRuleRepository.saveAndFlush(any(RateRule.class))).thenAnswer(invocation -> {
            RateRule saved = invocation.getArgument(0);
            saved.setVersion(1L);
            return saved;
        });

        RateRuleForm form = new RateRuleForm();
        form.setBaseRateCents(650);
        form.setPerOunceCents(30);
        form.setPerZoneCents(60);
        form.setMaxWeightOz(1120);
        form.setActive(true);
        form.setVersion(0L);

        RateRule updated = rateRuleService.updateRule(1L, form);
        assertThat(updated.getBaseRateCents()).isEqualTo(650);
        assertThat(updated.getVersion()).isEqualTo(1L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditEventPublisher).enqueue(eq(AuditEventType.RULE_UPDATED), eq("GROUND_ADVANTAGE"), payloadCaptor.capture());

        Map<String, Object> payload = payloadCaptor.getValue();
        assertThat(payload)
                .containsEntry("previousVersion", 0L)
                .containsEntry("newVersion", 1L);
        assertThat(payload).containsKeys("before", "after");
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
        rule.setVersion(version);
        rule.setUpdatedAt(Instant.now());
        return rule;
    }
}
