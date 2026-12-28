package com.shiprule.audit.outbox;

import com.shiprule.audit.AuditEventPublisher;
import com.shiprule.audit.AuditEventType;
import com.shiprule.audit.payload.OutboxReplayRequestedPayload;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.observability.ActorProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Operational visibility and controlled operator replay for terminally FAILED outbox events.
 */
@Service
public class OutboxOperationsService {

    private final OutboxRepository outboxRepository;
    private final AuditEventPublisher auditEventPublisher;
    private final ActorProvider actorProvider;
    private final Clock clock;

    public OutboxOperationsService(
            OutboxRepository outboxRepository,
            AuditEventPublisher auditEventPublisher,
            ActorProvider actorProvider,
            Clock clock
    ) {
        this.outboxRepository = outboxRepository;
        this.auditEventPublisher = auditEventPublisher;
        this.actorProvider = actorProvider;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public OutboxSummary getSummary() {
        long pending = outboxRepository.countByStatus(OutboxStatus.PENDING);
        long processing = outboxRepository.countByStatus(OutboxStatus.PROCESSING);
        long published = outboxRepository.countByStatus(OutboxStatus.PUBLISHED);
        long failed = outboxRepository.countByStatus(OutboxStatus.FAILED);
        Instant oldestPending = outboxRepository.findOldestPendingCreatedAt().orElse(null);
        Long ageSeconds = oldestPending == null
                ? null
                : Math.max(0L, Duration.between(oldestPending, Instant.now(clock)).getSeconds());
        return new OutboxSummary(pending, processing, published, failed, oldestPending, ageSeconds);
    }

    @Transactional(readOnly = true)
    public long countFailed() {
        return outboxRepository.countByStatus(OutboxStatus.FAILED);
    }

    @Transactional(readOnly = true)
    public Page<OutboxEvent> listEvents(OutboxStatus statusFilter, Pageable pageable) {
        if (statusFilter == null) {
            return outboxRepository.findAllByOrderByCreatedAtDescIdDesc(pageable);
        }
        return outboxRepository.findByStatusOrderByCreatedAtDescIdDesc(statusFilter, pageable);
    }

    /**
     * Atomically transitions a terminal FAILED outbox row back to PENDING while preserving
     * the original event_id, payload, and occurred_at timestamp, and emits a separate
     * OUTBOX_REPLAY_REQUESTED audit event in the same database transaction.
     */
    @Transactional
    public OutboxEvent replayFailedEvent(UUID eventId, String reason) {
        if (eventId == null) {
            throw new DomainException(ErrorCode.INVALID_REQUEST, "Event ID is required for outbox replay.");
        }
        String sanitizedReason = reason == null ? "" : reason.trim();
        if (sanitizedReason.isEmpty()) {
            throw new DomainException(ErrorCode.INVALID_REQUEST, "Operational replay reason is required.");
        }
        if (sanitizedReason.length() > 250) {
            sanitizedReason = sanitizedReason.substring(0, 250);
        }

        OutboxEvent existing = outboxRepository.findByEventId(eventId)
                .orElseThrow(() -> new DomainException(
                        ErrorCode.OUTBOX_EVENT_NOT_FOUND,
                        "Outbox event " + eventId + " was not found."
                ));

        if (existing.getStatus() != OutboxStatus.FAILED) {
            throw new DomainException(
                    ErrorCode.OUTBOX_NOT_REPLAYABLE,
                    "Outbox event " + eventId + " is currently " + existing.getStatus()
                            + "; only FAILED events can be replayed."
            );
        }

        String actor = actorProvider.currentActor();
        String previousError = sanitizeHistoricalFailureSummary(existing.getLastError());
        int nextReplayCount = existing.getReplayCount() + 1;

        int updated = outboxRepository.replayFailedEvent(eventId, actor);
        if (updated == 0) {
            throw new DomainException(
                    ErrorCode.OUTBOX_NOT_REPLAYABLE,
                    "Outbox event " + eventId + " was already replayed or changed status concurrently."
            );
        }

        OutboxReplayRequestedPayload auditPayload = new OutboxReplayRequestedPayload(
                existing.getEventId().toString(),
                existing.getEventType(),
                existing.getAggregateId(),
                actor,
                sanitizedReason,
                nextReplayCount,
                previousError
        );
        auditEventPublisher.enqueue(
                AuditEventType.OUTBOX_REPLAY_REQUESTED,
                "outbox-" + existing.getEventId(),
                auditPayload
        );

        return outboxRepository.findByEventId(eventId).orElse(existing);
    }

    private String sanitizeHistoricalFailureSummary(String storedError) {
        if (storedError == null || storedError.isBlank()) {
            return "NONE";
        }
        String trimmed = storedError.trim();
        if (trimmed.startsWith("SEND_FAILED (")
                || trimmed.startsWith("SEND_OUTCOME_UNKNOWN (")
                || trimmed.startsWith("SERIALIZATION_FAILED (")) {
            return trimmed.length() <= 200 ? trimmed : trimmed.substring(0, 200);
        }
        // Prevent legacy unsanitized exception text from propagating into Kafka replay audits.
        return "LEGACY_DELIVERY_FAILURE";
    }
}
