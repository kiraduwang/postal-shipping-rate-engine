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

        MDC.put(CorrelationIdContext.MDC_KEY, CorrelationIdContext.normalizeOrGenerate(event.correlationId()));
        try {
            boolean inserted = auditLogJdbcRepository.insertIfAbsent(event);
            if (!inserted) {
                log.info("Skipped duplicate audit event {}", event.eventId());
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
        if (event.eventType() == null || event.eventType().isBlank()) {
            throw new InvalidAuditEventException("Audit event is missing eventType.");
        }
        if (event.schemaVersion() != AuditEventPublisher.CURRENT_SCHEMA_VERSION) {
            throw new InvalidAuditEventException("Unsupported audit event schemaVersion: " + event.schemaVersion());
        }
        if (event.occurredAt() == null) {
            throw new InvalidAuditEventException("Audit event is missing occurredAt.");
        }
        if (event.correlationId() == null || event.correlationId().isBlank()) {
            throw new InvalidAuditEventException("Audit event is missing correlationId.");
        }
        if (event.actor() == null || event.actor().isBlank()) {
            throw new InvalidAuditEventException("Audit event is missing actor.");
        }
        if (event.aggregateId() == null || event.aggregateId().isBlank()) {
            throw new InvalidAuditEventException("Audit event is missing aggregateId.");
        }
        if (event.payload() == null || event.payload().isNull()) {
            throw new InvalidAuditEventException("Audit event is missing payload.");
        }
    }
}
