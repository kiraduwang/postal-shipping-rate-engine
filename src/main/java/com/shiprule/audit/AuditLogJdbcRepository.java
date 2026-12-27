package com.shiprule.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;

@Repository
public class AuditLogJdbcRepository {

    private static final String INSERT_IF_ABSENT_SQL = """
            INSERT INTO audit_log (
                event_id,
                event_type,
                schema_version,
                correlation_id,
                actor,
                aggregate_id,
                payload,
                occurred_at
            )
            VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
            ON CONFLICT (event_id) DO NOTHING
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public AuditLogJdbcRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public boolean insertIfAbsent(AuditEvent event) {
        String payloadJson;
        try {
            payloadJson = objectMapper.writeValueAsString(event.payload());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize audit event payload", ex);
        }

        int inserted = jdbcTemplate.update(
                INSERT_IF_ABSENT_SQL,
                event.eventId(),
                event.eventType(),
                event.schemaVersion(),
                event.correlationId(),
                event.actor(),
                event.aggregateId(),
                payloadJson,
                Timestamp.from(event.occurredAt())
        );
        return inserted > 0;
    }
}
