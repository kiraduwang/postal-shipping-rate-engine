package com.shiprule.audit.outbox;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OutboxRepository extends JpaRepository<OutboxEvent, Long> {

    /**
     * Claims next batch using PostgreSQL database CURRENT_TIMESTAMP for lease expiry so JVM clock
     * skew across nodes cannot prematurely reclaim or stall active leases.
     */
    @Query(value = """
            SELECT * FROM audit_outbox
            WHERE (status = 'PENDING' AND (next_attempt_at IS NULL OR next_attempt_at <= CURRENT_TIMESTAMP))
               OR (status = 'PROCESSING' AND claimed_at < CURRENT_TIMESTAMP - make_interval(secs => :leaseSeconds))
            ORDER BY id ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEvent> lockNextClaimableBatch(
            @Param("leaseSeconds") int leaseSeconds,
            @Param("batchSize") int batchSize
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE audit_outbox
            SET status = 'PROCESSING',
                claimed_at = CURRENT_TIMESTAMP,
                claimed_by = :claimToken
            WHERE id IN (:ids)
            """, nativeQuery = true)
    int markClaimed(
            @Param("ids") List<Long> ids,
            @Param("claimToken") String claimToken
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE audit_outbox
            SET status = 'PUBLISHED',
                published_at = CURRENT_TIMESTAMP,
                claimed_at = NULL,
                claimed_by = NULL,
                next_attempt_at = NULL,
                last_error = NULL
            WHERE id = :id
              AND status = 'PROCESSING'
              AND claimed_by = :claimToken
            """, nativeQuery = true)
    int markPublishedIfOwned(
            @Param("id") Long id,
            @Param("claimToken") String claimToken
    );

    /**
     * Schedules retries using PostgreSQL CURRENT_TIMESTAMP + make_interval(...) so retry eligibility
     * and lease reclamation share one authoritative database clock.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE audit_outbox
            SET status = :nextStatus,
                retry_count = :retryCount,
                last_error = :lastError,
                next_attempt_at = CASE
                    WHEN :nextStatus = 'PENDING' THEN CURRENT_TIMESTAMP + make_interval(secs => :backoffSeconds)
                    ELSE NULL
                END,
                claimed_at = NULL,
                claimed_by = NULL
            WHERE id = :id
              AND status = 'PROCESSING'
              AND claimed_by = :claimToken
            """, nativeQuery = true)
    int markFailureIfOwned(
            @Param("id") Long id,
            @Param("claimToken") String claimToken,
            @Param("nextStatus") String nextStatus,
            @Param("retryCount") int retryCount,
            @Param("lastError") String lastError,
            @Param("backoffSeconds") int backoffSeconds
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE audit_outbox
            SET status = 'PENDING',
                retry_count = 0,
                next_attempt_at = CURRENT_TIMESTAMP,
                claimed_at = NULL,
                claimed_by = NULL,
                last_error = NULL,
                replay_count = replay_count + 1,
                last_replayed_at = CURRENT_TIMESTAMP,
                last_replayed_by = :actor
            WHERE event_id = :eventId
              AND status = 'FAILED'
            """, nativeQuery = true)
    int replayFailedEvent(
            @Param("eventId") UUID eventId,
            @Param("actor") String actor
    );

    Optional<OutboxEvent> findByEventId(UUID eventId);

    Page<OutboxEvent> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);

    Page<OutboxEvent> findByStatusOrderByCreatedAtDescIdDesc(OutboxStatus status, Pageable pageable);

    long countByStatus(OutboxStatus status);

    @Query("SELECT MIN(e.createdAt) FROM OutboxEvent e WHERE e.status = com.shiprule.audit.outbox.OutboxStatus.PENDING")
    Optional<Instant> findOldestPendingCreatedAt();
}
