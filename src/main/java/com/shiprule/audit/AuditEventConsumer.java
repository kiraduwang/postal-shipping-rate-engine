package com.shiprule.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiprule.observability.CorrelationIdContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class AuditEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(AuditEventConsumer.class);

    private static final int MAX_EVENT_TYPE_LEN = 64;
    private static final int MAX_CORRELATION_ID_LEN = 64;
    private static final int MAX_ACTOR_LEN = 255;
    private static final int MAX_AGGREGATE_ID_LEN = 128;

    private final ObjectMapper objectMapper;
    private final AuditLogJdbcRepository auditLogJdbcRepository;

    public AuditEventConsumer(ObjectMapper objectMapper, AuditLogJdbcRepository auditLogJdbcRepository) {
        this.objectMapper = objectMapper;
        this.auditLogJdbcRepository = auditLogJdbcRepository;
    }

    @KafkaListener(topics = "${shiprule.kafka.audit-topic:shiprule.audit.events}")
    public void onAuditEvent(String rawMessage) {
        if (rawMessage == null || rawMessage.isBlank()) {
            throw new InvalidAuditEventException("Audit event message is blank.");
        }

        AuditEvent event;
        try {
            event = objectMapper.readValue(rawMessage, AuditEvent.class);
        } catch (Exception ex) {
            throw new InvalidAuditEventException("Audit event message could not be parsed as JSON.", ex);
        }

        validateEnvelope(event);

        String normalizedCorrelationId = CorrelationIdContext.normalizeOrGenerate(event.correlationId());
        AuditEvent sanitized = new AuditEvent(
                event.eventId(),
                event.eventType().trim(),
                event.schemaVersion(),
                event.occurredAt(),
                normalizedCorrelationId,
                event.actor().trim(),
                event.aggregateId().trim(),
                event.payload()
        );

        MDC.put(CorrelationIdContext.MDC_KEY, normalizedCorrelationId);
        try {
            boolean inserted = auditLogJdbcRepository.insertIfAbsent(sanitized);
            if (!inserted) {
                log.info("Skipped duplicate audit event {}", sanitized.eventId());
            }
        } finally {
            MDC.remove(CorrelationIdContext.MDC_KEY);
        }
    }

    private void validateEnvelope(AuditEvent event) {
        if (event == null) {
            throw new InvalidAuditEventException("Audit event deserialized to null.");
        }
        if (event.eventId() == null) {
            throw new InvalidAuditEventException("Audit event is missing eventId.");
        }
        if (event.eventType() == null || event.eventType().isBlank() || event.eventType().trim().length() > MAX_EVENT_TYPE_LEN) {
            throw new InvalidAuditEventException("Audit event has missing or oversized eventType.");
        }
        if (event.schemaVersion() != AuditEventPublisher.CURRENT_SCHEMA_VERSION) {
            throw new InvalidAuditEventException("Unsupported audit event schemaVersion: " + event.schemaVersion());
        }
        if (event.occurredAt() == null) {
            throw new InvalidAuditEventException("Audit event is missing occurredAt.");
        }
        if (event.correlationId() == null || event.correlationId().isBlank() || event.correlationId().trim().length() > MAX_CORRELATION_ID_LEN) {
            throw new InvalidAuditEventException("Audit event has missing or oversized correlationId.");
        }
        if (event.actor() == null || event.actor().isBlank() || event.actor().trim().length() > MAX_ACTOR_LEN) {
            throw new InvalidAuditEventException("Audit event has missing or oversized actor.");
        }
        if (event.aggregateId() == null || event.aggregateId().isBlank() || event.aggregateId().trim().length() > MAX_AGGREGATE_ID_LEN) {
            throw new InvalidAuditEventException("Audit event has missing or oversized aggregateId.");
        }
        if (event.payload() == null || !event.payload().isObject()) {
            throw new InvalidAuditEventException("Audit event payload must be a JSON object.");
        }
    }
}
