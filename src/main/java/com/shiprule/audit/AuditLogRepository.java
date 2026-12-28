package com.shiprule.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    Page<AuditLog> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);

    Page<AuditLog> findByEventTypeOrderByCreatedAtDescIdDesc(String eventType, Pageable pageable);

    Page<AuditLog> findByCorrelationIdOrderByCreatedAtDescIdDesc(String correlationId, Pageable pageable);

    Page<AuditLog> findByEventTypeAndCorrelationIdOrderByCreatedAtDescIdDesc(
            String eventType,
            String correlationId,
            Pageable pageable
    );

    long countByEventId(UUID eventId);
}
