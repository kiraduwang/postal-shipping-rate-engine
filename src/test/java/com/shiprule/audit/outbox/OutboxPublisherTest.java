package com.shiprule.audit.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiprule.observability.ShipRuleMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxPublisherTest {

    @Mock
    private OutboxRepository outboxRepository;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void validatesConfigurationConstraintsAtStartup() {
        ShipRuleMetrics metrics = new ShipRuleMetrics(new SimpleMeterRegistry());
        TransactionTemplate tx = immediateTxTemplate();

        assertThatThrownBy(() -> new OutboxPublisher(
                outboxRepository, kafkaTemplate, objectMapper, metrics, tx, true, true, 10, 0, 12, 240))
                .isInstanceOf(IllegalArgumentException.class);

        // leaseSeconds (180) <= batchSize (10) * (sendTimeoutSeconds (12) + overhead (6)) = 180 must fail fast (M5)
        assertThatThrownBy(() -> new OutboxPublisher(
                outboxRepository, kafkaTemplate, objectMapper, metrics, tx, true, true, 10, 5, 12, 180))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("leaseSeconds");
    }

    @Test
    @SuppressWarnings("unchecked")
    void separatesKafkaSuccessFromFinalizationFailureAndReportsNaNOnGaugeDbError() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ShipRuleMetrics metrics = new ShipRuleMetrics(registry);
        TransactionTemplate tx = immediateTxTemplate();

        OutboxPublisher publisher = new OutboxPublisher(
                outboxRepository, kafkaTemplate, objectMapper, metrics, tx, true, true, 5, 3, 5, 60);

        // Gauge reports NaN instead of -1 when DB count throws
        when(outboxRepository.countByStatus(OutboxStatus.FAILED)).thenThrow(new RuntimeException("DB down"));
        assertThat(registry.get("shiprule.audit.outbox.failed").gauge().value()).isNaN();

        // Kafka ack succeeds, DB markPublished throws -> must NOT record Kafka publish failure
        OutboxEvent evt = sampleEvent();
        when(outboxRepository.lockNextClaimableBatch(60, 5)).thenReturn(List.of(evt));
        @SuppressWarnings("unchecked")
        SendResult<String, String> sendResult = mock(SendResult.class);
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(sendResult));
        when(outboxRepository.markPublishedIfOwned(eq(1L), anyString()))
                .thenThrow(new RuntimeException("Transient DB drop after Kafka ack"));

        int published = publisher.publishPendingBatch();
        assertThat(published).isZero();
        assertThat(registry.find("shiprule.audit.publish.failures").counter()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void sanitizesOperatorErrorAndTransitionsToFailedAtMaxAttempts() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ShipRuleMetrics metrics = new ShipRuleMetrics(registry);
        TransactionTemplate tx = immediateTxTemplate();

        OutboxPublisher publisher = new OutboxPublisher(
                outboxRepository, kafkaTemplate, objectMapper, metrics, tx, true, true, 5, 2, 5, 60);

        OutboxEvent evt = sampleEvent();
        evt.setRetryCount(1); // Next failure hits maxRetries=2 -> FAILED
        when(outboxRepository.lockNextClaimableBatch(60, 5)).thenReturn(List.of(evt));
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("secret-broker-host:9092 refused")));
        when(outboxRepository.markFailureIfOwned(eq(1L), anyString(), eq("FAILED"), eq(2), anyString(), eq(0)))
                .thenReturn(1);

        int published = publisher.publishPendingBatch();
        assertThat(published).isZero();
        verify(outboxRepository).markFailureIfOwned(
                eq(1L), anyString(), eq("FAILED"), eq(2),
                eq("SEND_FAILED (ExecutionException): Kafka publish rejected or broker unreachable"),
                eq(0)
        );
        assertThat(registry.get("shiprule.audit.publish.failures").counter().count()).isEqualTo(1.0);
    }

    private OutboxEvent sampleEvent() {
        OutboxEvent evt = new OutboxEvent();
        evt.setId(1L);
        evt.setEventId(UUID.randomUUID());
        evt.setEventType("QUOTE_ISSUED");
        evt.setSchemaVersion(1);
        evt.setTopic("shiprule.audit.events");
        evt.setPartitionKey("agg-1");
        evt.setCorrelationId("corr-1");
        evt.setActor("admin");
        evt.setAggregateId("agg-1");
        evt.setPayload(objectMapper.valueToTree(Map.of("totalCents", 1650)));
        evt.setStatus(OutboxStatus.PENDING);
        evt.setOccurredAt(Instant.now());
        evt.setCreatedAt(Instant.now());
        return evt;
    }

    private TransactionTemplate immediateTxTemplate() {
        return new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(mock(TransactionStatus.class));
            }
        };
    }
}
