package com.shiprule.audit.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiprule.audit.AuditEvent;
import com.shiprule.observability.CorrelationIdContext;
import com.shiprule.observability.ShipRuleMetrics;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Three-stage outbox publisher:
 * 1) Short DB transaction claims PENDING (or lease-expired PROCESSING) rows via FOR UPDATE SKIP LOCKED.
 * 2) Kafka sends execute outside any open DB transaction so locks/connections are never held during network I/O.
 * 3) Short DB transaction conditionally marks each claimed row PUBLISHED or schedules exponential retry backoff.
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final long MAX_BACKOFF_SECONDS = 60L;

    private final OutboxRepository outboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final ShipRuleMetrics metrics;
    private final TransactionTemplate transactionTemplate;
    private final String instanceId = "outbox-" + UUID.randomUUID().toString().substring(0, 8);
    private final boolean enabled;
    private final int batchSize;
    private final int maxRetries;
    private final long sendTimeoutSeconds;
    private final long leaseSeconds;

    public OutboxPublisher(
            OutboxRepository outboxRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            ShipRuleMetrics metrics,
            TransactionTemplate transactionTemplate,
            @Value("${shiprule.outbox.enabled:true}") boolean enabled,
            @Value("${shiprule.outbox.batch-size:50}") int batchSize,
            @Value("${shiprule.outbox.max-retries:5}") int maxRetries,
            @Value("${shiprule.outbox.send-timeout-seconds:12}") long sendTimeoutSeconds,
            @Value("${shiprule.outbox.lease-seconds:60}") long leaseSeconds
    ) {
        this.outboxRepository = outboxRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
        this.transactionTemplate = transactionTemplate;
        this.enabled = enabled;
        this.batchSize = batchSize;
        this.maxRetries = maxRetries;
        this.sendTimeoutSeconds = sendTimeoutSeconds;
        this.leaseSeconds = leaseSeconds;

        this.metrics.registerOutboxPendingGauge(() -> safeCount(OutboxStatus.PENDING));
        this.metrics.registerOutboxFailedGauge(() -> safeCount(OutboxStatus.FAILED));
    }

    @Scheduled(fixedDelayString = "${shiprule.outbox.poll-delay-ms:1000}")
    public int publishPendingBatch() {
        if (!enabled) {
            return 0;
        }

        List<OutboxEvent> claimed = claimBatch();
        int publishedCount = 0;

        for (OutboxEvent event : claimed) {
            try {
                AuditEvent envelope = new AuditEvent(
                        event.getEventId(),
                        event.getEventType(),
                        event.getSchemaVersion(),
                        event.getOccurredAt(),
                        event.getCorrelationId(),
                        event.getActor(),
                        event.getAggregateId(),
                        event.getPayload()
                );
                String serialized = objectMapper.writeValueAsString(envelope);
                ProducerRecord<String, String> record = new ProducerRecord<>(
                        event.getTopic(),
                        event.getPartitionKey(),
                        serialized
                );
                record.headers().add(new RecordHeader(
                        CorrelationIdContext.HEADER_NAME,
                        event.getCorrelationId().getBytes(StandardCharsets.UTF_8)
                ));
                record.headers().add(new RecordHeader(
                        "X-Event-Id",
                        event.getEventId().toString().getBytes(StandardCharsets.UTF_8)
                ));

                kafkaTemplate.send(record).get(sendTimeoutSeconds, TimeUnit.SECONDS);
                markPublished(event.getId());
                publishedCount++;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.warn("Outbox publisher interrupted during Kafka send for event {}; stopping batch",
                        event.getEventId());
                break;
            } catch (Exception ex) {
                markRetryOrFailed(event.getId(), ex);
                metrics.recordAuditPublishFailure();
            }
        }

        return publishedCount;
    }

    private List<OutboxEvent> claimBatch() {
        List<OutboxEvent> result = transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            Instant leaseCutoff = now.minusSeconds(leaseSeconds);
            List<OutboxEvent> batch = outboxRepository.lockNextClaimableBatch(now, leaseCutoff, batchSize);
            for (OutboxEvent event : batch) {
                event.setStatus(OutboxStatus.PROCESSING);
                event.setClaimedAt(now);
                event.setClaimedBy(instanceId);
            }
            return outboxRepository.saveAllAndFlush(batch);
        });
        return result == null ? Collections.emptyList() : result;
    }

    private void markPublished(Long outboxId) {
        transactionTemplate.executeWithoutResult(status ->
                outboxRepository.findByIdAndStatusAndClaimedBy(outboxId, OutboxStatus.PROCESSING, instanceId)
                        .ifPresent(event -> {
                            event.setStatus(OutboxStatus.PUBLISHED);
                            event.setPublishedAt(Instant.now());
                            event.setClaimedAt(null);
                            event.setClaimedBy(null);
                            event.setNextAttemptAt(null);
                            event.setLastError(null);
                            outboxRepository.save(event);
                        })
        );
    }

    private void markRetryOrFailed(Long outboxId, Exception ex) {
        transactionTemplate.executeWithoutResult(status ->
                outboxRepository.findByIdAndStatusAndClaimedBy(outboxId, OutboxStatus.PROCESSING, instanceId)
                        .ifPresent(event -> {
                            int nextRetry = event.getRetryCount() + 1;
                            event.setRetryCount(nextRetry);
                            event.setLastError(truncateError(ex.getMessage()));
                            event.setClaimedAt(null);
                            event.setClaimedBy(null);

                            if (nextRetry >= maxRetries) {
                                event.setStatus(OutboxStatus.FAILED);
                                event.setNextAttemptAt(null);
                                log.error("Outbox event {} exceeded max retries ({}) and was marked FAILED",
                                        event.getEventId(), maxRetries, ex);
                            } else {
                                long backoffSeconds = Math.min(MAX_BACKOFF_SECONDS, 1L << Math.min(nextRetry, 6));
                                event.setStatus(OutboxStatus.PENDING);
                                event.setNextAttemptAt(Instant.now().plusSeconds(backoffSeconds));
                                log.warn("Outbox publish failed for event {} (attempt {}/{}); retrying in {}s: {}",
                                        event.getEventId(), nextRetry, maxRetries, backoffSeconds, ex.getMessage());
                            }
                            outboxRepository.save(event);
                        })
        );
    }

    private long safeCount(OutboxStatus status) {
        try {
            return outboxRepository.countByStatus(status);
        } catch (Exception ex) {
            return -1L;
        }
    }

    private String truncateError(String message) {
        if (message == null || message.isBlank()) {
            return "Kafka publish failed";
        }
        return message.length() <= 500 ? message : message.substring(0, 500);
    }
}
