package com.shiprule.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiprule.audit.outbox.OutboxEvent;
import com.shiprule.audit.outbox.OutboxRepository;
import com.shiprule.audit.outbox.OutboxStatus;
import com.shiprule.observability.ActorProvider;
import com.shiprule.observability.CorrelationIdContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class AuditEventPublisher {

    public static final int CURRENT_SCHEMA_VERSION = 1;

    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final ActorProvider actorProvider;
    private final String auditTopic;

    public AuditEventPublisher(
            OutboxRepository outboxRepository,
            ObjectMapper objectMapper,
            ActorProvider actorProvider,
            @Value("${shiprule.kafka.audit-topic:shiprule.audit.events}") String auditTopic
    ) {
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.actorProvider = actorProvider;
        this.auditTopic = auditTopic;
    }

    @Transactional
    public UUID enqueue(AuditEventType eventType, String aggregateId, Object payload) {
        UUID eventId = UUID.randomUUID();
        Instant now = Instant.now();
        JsonNode payloadNode = objectMapper.valueToTree(payload);

        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setEventId(eventId);
        outboxEvent.setEventType(eventType.name());
        outboxEvent.setSchemaVersion(CURRENT_SCHEMA_VERSION);
        outboxEvent.setTopic(auditTopic);
        outboxEvent.setPartitionKey(aggregateId);
        outboxEvent.setCorrelationId(CorrelationIdContext.currentOrGenerate());
        outboxEvent.setActor(actorProvider.currentActor());
        outboxEvent.setAggregateId(aggregateId);
        outboxEvent.setPayload(payloadNode);
        outboxEvent.setStatus(OutboxStatus.PENDING);
        outboxEvent.setRetryCount(0);
        outboxEvent.setOccurredAt(now);
        outboxEvent.setCreatedAt(now);

        outboxRepository.save(outboxEvent);
        return eventId;
    }
}
