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
 * 1) Short DB transaction claims PENDING (or lease-expired PROCESSING) rows via FOR UPDATE SKIP LOCKED
 *    with a unique per-batch claim token.
 * 2) Kafka sends execute outside any open DB transaction so locks/connections are never held during network I/O.
 * 3) Short DB transaction performs an atomic conditional UPDATE gated on (id, status='PROCESSING', claimed_by=claimToken)
 *    so a stale worker whose lease expired can never overwrite a concurrent reclamation.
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
            @Value("${shiprule.outbox.batch-size:10}") int batchSize,
            @Value("${shiprule.outbox.max-retries:5}") int maxRetries,
            @Value("${shiprule.outbox.send-timeout-seconds:12}") long sendTimeoutSeconds,
            @Value("${shiprule.outbox.lease-seconds:180}") long leaseSeconds
    ) {
        if (batchSize <= 0 || sendTimeoutSeconds <= 0 || leaseSeconds <= 0) {
            throw new IllegalArgumentException("Outbox batchSize, sendTimeoutSeconds, and leaseSeconds must be positive.");
        }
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

        String claimToken = "batch-" + UUID.randomUUID();
        List<OutboxEvent> claimed = claimBatch(claimToken);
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
                boolean updated = markPublished(event.getId(), claimToken);
                if (updated) {
                    publishedCount++;
                } else {
                    log.warn("Outbox event {} lease '{}' was already reclaimed before publish finalization",
                            event.getEventId(), claimToken);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.warn("Outbox publisher interrupted during Kafka send for event {}; stopping batch",
                        event.getEventId());
                break;
            } catch (Exception ex) {
                markRetryOrFailed(event, claimToken, ex);
                metrics.recordAuditPublishFailure();
            }
        }

        return publishedCount;
    }

    private List<OutboxEvent> claimBatch(String claimToken) {
        List<OutboxEvent> result = transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            Instant leaseCutoff = now.minusSeconds(leaseSeconds);
            List<OutboxEvent> batch = outboxRepository.lockNextClaimableBatch(now, leaseCutoff, batchSize);
            for (OutboxEvent event : batch) {
                event.setStatus(OutboxStatus.PROCESSING);
                event.setClaimedAt(now);
                event.setClaimedBy(claimToken);
            }
            return outboxRepository.saveAllAndFlush(batch);
        });
        return result == null ? Collections.emptyList() : result;
    }

    private boolean markPublished(Long outboxId, String claimToken) {
        Boolean updated = transactionTemplate.execute(status ->
                outboxRepository.markPublishedIfOwned(outboxId, claimToken, Instant.now()) > 0
        );
        return Boolean.TRUE.equals(updated);
    }

    private void markRetryOrFailed(OutboxEvent event, String claimToken, Exception ex) {
        int nextRetry = event.getRetryCount() + 1;
        String truncatedError = truncateError(ex.getMessage());
        OutboxStatus nextStatus;
        Instant nextAttemptAt;

        if (nextRetry >= maxRetries) {
            nextStatus = OutboxStatus.FAILED;
            nextAttemptAt = null;
            log.error("Outbox event {} exceeded max retries ({}) and was marked FAILED",
                    event.getEventId(), maxRetries, ex);
        } else {
            long backoffSeconds = Math.min(MAX_BACKOFF_SECONDS, 1L << Math.min(nextRetry, 6));
            nextStatus = OutboxStatus.PENDING;
            nextAttemptAt = Instant.now().plusSeconds(backoffSeconds);
            log.warn("Outbox publish failed for event {} (attempt {}/{}); retrying in {}s: {}",
                    event.getEventId(), nextRetry, maxRetries, backoffSeconds, ex.getMessage());
        }

        transactionTemplate.executeWithoutResult(status -> {
            int updated = outboxRepository.markFailureIfOwned(
                    event.getId(),
                    claimToken,
                    nextStatus.name(),
                    nextRetry,
                    truncatedError,
                    nextAttemptAt
            );
            if (updated == 0) {
                log.warn("Outbox event {} lease '{}' was already reclaimed before failure finalization",
                        event.getEventId(), claimToken);
            }
        });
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
