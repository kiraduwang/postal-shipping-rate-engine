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
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Three-stage outbox publisher:
 * 1) Short DB transaction claims PENDING (or lease-expired PROCESSING) rows via FOR UPDATE SKIP LOCKED
 *    with PostgreSQL CURRENT_TIMESTAMP lease tracking and a unique per-batch claim token.
 * 2) Kafka sends execute outside any open DB transaction so DB locks/connections are never held during network I/O.
 * 3) Short DB transaction performs an atomic conditional UPDATE gated on (id, status='PROCESSING', claimed_by=claimToken)
 *    with PostgreSQL CURRENT_TIMESTAMP retry scheduling so JVM clock skew cannot break ownership or backoff.
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final int MAX_BACKOFF_SECONDS = 60;
    // Allowance per event for Kafka max.block.ms (5s) + serialization/DB finalization overhead (1s).
    private static final long PER_EVENT_OVERHEAD_SECONDS = 6L;

    private final OutboxRepository outboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final ShipRuleMetrics metrics;
    private final TransactionTemplate transactionTemplate;
    private final boolean enabled;
    private final boolean pollingEnabled;
    private final int batchSize;
    private final int maxRetries;
    private final long sendTimeoutSeconds;
    private final int leaseSeconds;

    public OutboxPublisher(
            OutboxRepository outboxRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            ShipRuleMetrics metrics,
            TransactionTemplate transactionTemplate,
            @Value("${shiprule.outbox.enabled:true}") boolean enabled,
            @Value("${shiprule.outbox.polling-enabled:true}") boolean pollingEnabled,
            @Value("${shiprule.outbox.batch-size:10}") int batchSize,
            @Value("${shiprule.outbox.max-retries:5}") int maxRetries,
            @Value("${shiprule.outbox.send-timeout-seconds:12}") long sendTimeoutSeconds,
            @Value("${shiprule.outbox.lease-seconds:240}") int leaseSeconds
    ) {
        if (batchSize <= 0 || maxRetries <= 0 || sendTimeoutSeconds <= 0 || leaseSeconds <= 0) {
            throw new IllegalArgumentException(
                    "Outbox batchSize, maxRetries, sendTimeoutSeconds, and leaseSeconds must all be positive."
            );
        }
        long minLeaseBudget = (long) batchSize * (sendTimeoutSeconds + PER_EVENT_OVERHEAD_SECONDS);
        if (leaseSeconds <= minLeaseBudget) {
            throw new IllegalArgumentException(
                    "Outbox leaseSeconds (" + leaseSeconds + ") must exceed worst-case batch budget "
                            + minLeaseBudget + "s (batchSize * (sendTimeoutSeconds + producer/DB overhead))."
            );
        }

        this.outboxRepository = outboxRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
        this.transactionTemplate = transactionTemplate;
        this.enabled = enabled;
        this.pollingEnabled = pollingEnabled;
        this.batchSize = batchSize;
        this.maxRetries = maxRetries;
        this.sendTimeoutSeconds = sendTimeoutSeconds;
        this.leaseSeconds = leaseSeconds;

        this.metrics.registerOutboxPendingGauge(() -> safeCount(OutboxStatus.PENDING));
        this.metrics.registerOutboxFailedGauge(() -> safeCount(OutboxStatus.FAILED));
    }

    @Scheduled(fixedDelayString = "${shiprule.outbox.poll-delay-ms:1000}")
    public void scheduledPublish() {
        if (!pollingEnabled) {
            return;
        }
        publishPendingBatch();
    }

    public int publishPendingBatch() {
        if (!enabled) {
            return 0;
        }

        String claimToken = "batch-" + UUID.randomUUID();
        List<OutboxEvent> claimed = claimBatch(claimToken);
        int publishedCount = 0;

        for (OutboxEvent event : claimed) {
            ProducerRecord<String, String> record;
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
                record = new ProducerRecord<>(event.getTopic(), event.getPartitionKey(), serialized);
                record.headers().add(new RecordHeader(
                        CorrelationIdContext.HEADER_NAME,
                        event.getCorrelationId().getBytes(StandardCharsets.UTF_8)
                ));
                record.headers().add(new RecordHeader(
                        "X-Event-Id",
                        event.getEventId().toString().getBytes(StandardCharsets.UTF_8)
                ));
            } catch (Exception ex) {
                recordFailureSafely(event, claimToken, "SERIALIZATION_FAILED", ex);
                metrics.recordAuditPublishFailure();
                continue;
            }

            try {
                kafkaTemplate.send(record).get(sendTimeoutSeconds, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.warn("Outbox publisher interrupted during Kafka send for event {}; stopping batch",
                        event.getEventId());
                break;
            } catch (TimeoutException ex) {
                recordFailureSafely(event, claimToken, "SEND_OUTCOME_UNKNOWN", ex);
                metrics.recordAuditPublishFailure();
                continue;
            } catch (Exception ex) {
                recordFailureSafely(event, claimToken, "SEND_FAILED", ex);
                metrics.recordAuditPublishFailure();
                continue;
            }

            try {
                boolean updated = markPublished(event.getId(), claimToken);
                if (updated) {
                    publishedCount++;
                } else {
                    log.warn("LEASE_LOST: Outbox event {} lease '{}' was already reclaimed before publish finalization",
                            event.getEventId(), claimToken);
                }
            } catch (Exception ex) {
                log.error("FINALIZATION_FAILED: Kafka acknowledged event {}, but PostgreSQL markPublished failed; lease expiry will recover idempotently ({})",
                        event.getEventId(), ex.getClass().getSimpleName());
            }
        }

        return publishedCount;
    }

    private List<OutboxEvent> claimBatch(String claimToken) {
        List<OutboxEvent> result = transactionTemplate.execute(status -> {
            List<OutboxEvent> batch = outboxRepository.lockNextClaimableBatch(leaseSeconds, batchSize);
            if (batch.isEmpty()) {
                return Collections.<OutboxEvent>emptyList();
            }
            List<Long> ids = batch.stream().map(OutboxEvent::getId).toList();
            outboxRepository.markClaimed(ids, claimToken);
            return batch;
        });
        return result == null ? Collections.emptyList() : result;
    }

    private boolean markPublished(Long outboxId, String claimToken) {
        Boolean updated = transactionTemplate.execute(status ->
                outboxRepository.markPublishedIfOwned(outboxId, claimToken) > 0
        );
        return Boolean.TRUE.equals(updated);
    }

    private void recordFailureSafely(OutboxEvent event, String claimToken, String category, Exception ex) {
        int nextRetry = event.getRetryCount() + 1;
        String sanitizedError = sanitizeOperatorError(category, ex);
        OutboxStatus nextStatus;
        int backoffSeconds = 0;

        if (nextRetry >= maxRetries) {
            nextStatus = OutboxStatus.FAILED;
        } else {
            backoffSeconds = Math.min(MAX_BACKOFF_SECONDS, 1 << Math.min(nextRetry, 6));
            nextStatus = OutboxStatus.PENDING;
        }

        final int appliedBackoff = backoffSeconds;
        try {
            Integer updated = transactionTemplate.execute(status -> outboxRepository.markFailureIfOwned(
                    event.getId(),
                    claimToken,
                    nextStatus.name(),
                    nextRetry,
                    sanitizedError,
                    appliedBackoff
            ));
            if (updated == null || updated == 0) {
                log.warn("LEASE_LOST: Outbox event {} lease '{}' was reclaimed before failure finalization",
                        event.getEventId(), claimToken);
                return;
            }
            if (nextStatus == OutboxStatus.FAILED) {
                log.error("Outbox event {} exceeded max attempts ({}) and transitioned to FAILED ({})",
                        event.getEventId(), maxRetries, sanitizedError);
            } else {
                log.warn("Outbox publish failed for event {} (attempt {}/{}); scheduled retry in {}s ({})",
                        event.getEventId(), nextRetry, maxRetries, appliedBackoff, sanitizedError);
            }
        } catch (Exception dbEx) {
            log.error("FINALIZATION_FAILED: Could not persist retry/failure state for outbox event {} ({}); lease expiry will reclaim it",
                    event.getEventId(), dbEx.getClass().getSimpleName());
        }
    }

    private Number safeCount(OutboxStatus status) {
        try {
            return outboxRepository.countByStatus(status);
        } catch (Exception ex) {
            return Double.NaN;
        }
    }

    private String sanitizeOperatorError(String category, Exception ex) {
        String type = ex == null ? "UnknownException" : ex.getClass().getSimpleName();
        String summary = switch (category) {
            case "SERIALIZATION_FAILED" -> "Audit envelope serialization error";
            case "SEND_OUTCOME_UNKNOWN" -> "Kafka broker acknowledgement timed out";
            default -> "Kafka publish rejected or broker unreachable";
        };
        String combined = category + " (" + type + "): " + summary;
        return combined.length() <= 500 ? combined : combined.substring(0, 500);
    }
}
