package com.shiprule.review;

import com.shiprule.audit.AuditEventPublisher;
import com.shiprule.audit.AuditEventType;
import com.shiprule.audit.payload.ManualReviewDecisionPayload;
import com.shiprule.audit.payload.ManualReviewQueuedPayload;
import com.shiprule.config.DomainConstraints;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.observability.ActorProvider;
import com.shiprule.observability.CorrelationIdContext;
import com.shiprule.observability.ShipRuleMetrics;
import jakarta.persistence.OptimisticLockException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;

@Service
public class ManualReviewService {

    private final ManualReviewRepository manualReviewRepository;
    private final AuditEventPublisher auditEventPublisher;
    private final ActorProvider actorProvider;
    private final ShipRuleMetrics metrics;
    private final Clock clock;

    public ManualReviewService(
            ManualReviewRepository manualReviewRepository,
            AuditEventPublisher auditEventPublisher,
            ActorProvider actorProvider,
            ShipRuleMetrics metrics,
            Clock clock
    ) {
        this.manualReviewRepository = manualReviewRepository;
        this.auditEventPublisher = auditEventPublisher;
        this.actorProvider = actorProvider;
        this.metrics = metrics;
        this.clock = clock;
    }

    @Transactional
    public ManualReview queueForReview(
            String rawPayload,
            String reason,
            Double confidenceScore,
            String reasonCategory
    ) {
        String safeReason = truncate(reason, 255);
        Double safeConfidence = DomainConstraints.validConfidenceOrNull(confidenceScore);
        String correlationId = CorrelationIdContext.currentOrGenerate();

        ManualReview review = new ManualReview();
        review.setRawPayload(rawPayload);
        review.setReason(safeReason);
        review.setConfidenceScore(safeConfidence);
        review.setStatus(ReviewStatus.PENDING);
        review.setCorrelationId(correlationId);
        review.setCreatedAt(Instant.now(clock));

        ManualReview saved = manualReviewRepository.saveAndFlush(review);

        // Redact raw shipment payload from audit trail to minimize PII spread across Kafka/audit logs.
        ManualReviewQueuedPayload auditPayload = new ManualReviewQueuedPayload(
                saved.getId(),
                saved.getStatus().name(),
                reasonCategory,
                safeReason,
                safeConfidence,
                rawPayload == null ? 0 : rawPayload.length(),
                sha256Hex(rawPayload == null ? "" : rawPayload)
        );

        auditEventPublisher.enqueue(
                AuditEventType.MANUAL_REVIEW_QUEUED,
                "review-" + saved.getId(),
                auditPayload
        );
        recordManualReviewAfterCommit(reasonCategory);
        return saved;
    }

    @Transactional(readOnly = true)
    public Page<ManualReview> listReviews(ReviewStatus statusFilter, Pageable pageable) {
        if (statusFilter == null) {
            return manualReviewRepository.findAllByOrderByCreatedAtDescIdDesc(pageable);
        }
        return manualReviewRepository.findByStatusOrderByCreatedAtDescIdDesc(statusFilter, pageable);
    }

    @Transactional(readOnly = true)
    public long countPending() {
        return manualReviewRepository.countByStatus(ReviewStatus.PENDING);
    }

    @Transactional
    public ManualReview resolveReview(Long id, ReviewDecisionForm form) {
        if (form.getDecision() != ReviewStatus.APPROVED && form.getDecision() != ReviewStatus.REJECTED) {
            throw new DomainException(
                    ErrorCode.INVALID_REQUEST,
                    "Manual review decision must be APPROVED or REJECTED."
            );
        }

        ManualReview review = manualReviewRepository.findById(id)
                .orElseThrow(() -> new DomainException(
                        ErrorCode.REVIEW_NOT_FOUND,
                        "Manual review item " + id + " was not found."
                ));

        if (review.getStatus() != ReviewStatus.PENDING) {
            throw new DomainException(
                    ErrorCode.REVIEW_ALREADY_RESOLVED,
                    "Manual review item " + id + " has already been " + review.getStatus() + "."
            );
        }

        if (!Objects.equals(review.getVersion(), form.getVersion())) {
            throw new DomainException(
                    ErrorCode.STALE_VERSION,
                    "Manual review item " + id + " was updated by another operator. Reload and retry."
            );
        }

        String actor = actorProvider.currentActor();
        review.setStatus(form.getDecision());
        review.setReviewedBy(actor);
        review.setReviewedAt(Instant.now(clock));
        review.setReviewNotes(form.getReviewNotes() == null ? null : truncate(form.getReviewNotes().trim(), 500));

        ManualReview saved;
        try {
            saved = manualReviewRepository.saveAndFlush(review);
        } catch (ObjectOptimisticLockingFailureException | OptimisticLockException ex) {
            throw new DomainException(
                    ErrorCode.STALE_VERSION,
                    "Manual review item " + id + " was concurrently modified by another operator.",
                    ex
            );
        }

        AuditEventType eventType = saved.getStatus() == ReviewStatus.APPROVED
                ? AuditEventType.MANUAL_REVIEW_APPROVED
                : AuditEventType.MANUAL_REVIEW_REJECTED;

        ManualReviewDecisionPayload auditPayload = new ManualReviewDecisionPayload(
                saved.getId(),
                saved.getStatus().name(),
                actor,
                saved.getReviewNotes() != null && !saved.getReviewNotes().isBlank(),
                saved.getVersion()
        );

        auditEventPublisher.enqueue(eventType, "review-" + saved.getId(), auditPayload);
        return saved;
    }

    private void recordManualReviewAfterCommit(String reasonCategory) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safeRecordManualReview(reasonCategory);
                }
            });
        } else {
            safeRecordManualReview(reasonCategory);
        }
    }

    private void safeRecordManualReview(String reasonCategory) {
        try {
            metrics.recordManualReviewQueued(reasonCategory);
        } catch (RuntimeException ignored) {
            // Telemetry failure must never disrupt committed review state.
        }
    }

    private String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }
}
