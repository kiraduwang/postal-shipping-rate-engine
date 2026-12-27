package com.shiprule.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    Page<AuditLog> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<AuditLog> findByEventTypeOrderByCreatedAtDesc(String eventType, Pageable pageable);

    Page<AuditLog> findByCorrelationIdOrderByCreatedAtDesc(String correlationId, Pageable pageable);

    Page<AuditLog> findByEventTypeAndCorrelationIdOrderByCreatedAtDesc(
            String eventType,
            String correlationId,
            Pageable pageable
    );

    long countByEventId(UUID eventId);
}
