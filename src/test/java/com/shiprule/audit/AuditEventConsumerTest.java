package com.shiprule.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AuditEventConsumerTest {

    @Mock
    private AuditLogJdbcRepository auditLogJdbcRepository;

    private AuditEventConsumer consumer;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        consumer = new AuditEventConsumer(objectMapper, auditLogJdbcRepository);
    }

    @Test
    void throwsInvalidAuditEventExceptionOnMalformedJson() {
        assertThatThrownBy(() -> consumer.onAuditEvent("{not-json"))
                .isInstanceOf(InvalidAuditEventException.class);
        verify(auditLogJdbcRepository, never()).insertIfAbsent(any());
    }

    @Test
    void throwsInvalidAuditEventExceptionOnNullJsonLiteral() {
        assertThatThrownBy(() -> consumer.onAuditEvent("null"))
                .isInstanceOf(InvalidAuditEventException.class);
        verify(auditLogJdbcRepository, never()).insertIfAbsent(any());
    }

    @Test
    void throwsInvalidAuditEventExceptionOnUnsupportedSchemaVersion() {
        String unsupported = """
                {
                  "eventId": "11111111-2222-3333-4444-555555555555",
                  "eventType": "QUOTE_ISSUED",
                  "schemaVersion": 99,
                  "occurredAt": "2026-12-27T00:00:00Z",
                  "correlationId": "corr-1",
                  "actor": "dev-operator",
                  "aggregateId": "agg-1",
                  "payload": {"totalCents": 1000}
                }
                """;
        assertThatThrownBy(() -> consumer.onAuditEvent(unsupported))
                .isInstanceOf(InvalidAuditEventException.class);
        verify(auditLogJdbcRepository, never()).insertIfAbsent(any());
    }
}
