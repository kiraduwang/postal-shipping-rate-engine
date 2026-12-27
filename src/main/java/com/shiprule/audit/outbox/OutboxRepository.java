package com.shiprule.audit.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface OutboxRepository extends JpaRepository<OutboxEvent, Long> {

    @Query(value = """
            SELECT * FROM audit_outbox
            WHERE (status = 'PENDING' AND (next_attempt_at IS NULL OR next_attempt_at <= :now))
               OR (status = 'PROCESSING' AND claimed_at < :leaseCutoff)
            ORDER BY id ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEvent> lockNextClaimableBatch(
            @Param("now") Instant now,
            @Param("leaseCutoff") Instant leaseCutoff,
            @Param("batchSize") int batchSize
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE audit_outbox
            SET status = 'PUBLISHED',
                published_at = :publishedAt,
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
            @Param("claimToken") String claimToken,
            @Param("publishedAt") Instant publishedAt
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE audit_outbox
            SET status = :nextStatus,
                retry_count = :retryCount,
                last_error = :lastError,
                next_attempt_at = :nextAttemptAt,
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
            @Param("nextAttemptAt") Instant nextAttemptAt
    );

    long countByStatus(OutboxStatus status);
}
