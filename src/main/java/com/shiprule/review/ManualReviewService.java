package com.shiprule.review;

import com.shiprule.audit.AuditEventPublisher;
import com.shiprule.audit.AuditEventType;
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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

@Service
public class ManualReviewService {

    private final ManualReviewRepository manualReviewRepository;
    private final AuditEventPublisher auditEventPublisher;
    private final ActorProvider actorProvider;
    private final ShipRuleMetrics metrics;

    public ManualReviewService(
            ManualReviewRepository manualReviewRepository,
            AuditEventPublisher auditEventPublisher,
            ActorProvider actorProvider,
            ShipRuleMetrics metrics
    ) {
        this.manualReviewRepository = manualReviewRepository;
        this.auditEventPublisher = auditEventPublisher;
        this.actorProvider = actorProvider;
        this.metrics = metrics;
    }

    @Transactional
    public ManualReview queueForReview(
            String rawPayload,
            String reason,
            Double confidenceScore,
            String reasonCategory
    ) {
        String safeReason = truncate(reason, 255);
        String correlationId = CorrelationIdContext.currentOrGenerate();

        ManualReview review = new ManualReview();
        review.setRawPayload(rawPayload);
        review.setReason(safeReason);
        review.setConfidenceScore(confidenceScore);
        review.setStatus(ReviewStatus.PENDING);
        review.setCorrelationId(correlationId);
        review.setCreatedAt(Instant.now());

        ManualReview saved = manualReviewRepository.saveAndFlush(review);

        // Redact raw shipment payload from audit trail to minimize PII spread across Kafka/audit logs
        Map<String, Object> auditPayload = new LinkedHashMap<>();
        auditPayload.put("reviewId", saved.getId());
        auditPayload.put("status", saved.getStatus().name());
        auditPayload.put("reasonCategory", reasonCategory);
        auditPayload.put("reason", safeReason);
        auditPayload.put("confidenceScore", confidenceScore);
        auditPayload.put("payloadLength", rawPayload == null ? 0 : rawPayload.length());
        auditPayload.put("payloadSha256", sha256Hex(rawPayload == null ? "" : rawPayload));

        auditEventPublisher.enqueue(
                AuditEventType.MANUAL_REVIEW_QUEUED,
                "review-" + saved.getId(),
                auditPayload
        );
        metrics.recordManualReviewQueued(reasonCategory);
        return saved;
    }

    @Transactional(readOnly = true)
    public Page<ManualReview> listReviews(ReviewStatus statusFilter, Pageable pageable) {
        if (statusFilter == null) {
            return manualReviewRepository.findAllByOrderByCreatedAtDesc(pageable);
        }
        return manualReviewRepository.findByStatusOrderByCreatedAtDesc(statusFilter, pageable);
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
                        ErrorCode.SERVICE_NOT_FOUND,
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
        review.setReviewedAt(Instant.now());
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

        Map<String, Object> auditPayload = new LinkedHashMap<>();
        auditPayload.put("reviewId", saved.getId());
        auditPayload.put("status", saved.getStatus().name());
        auditPayload.put("reviewedBy", actor);
        auditPayload.put("hasReviewNotes", saved.getReviewNotes() != null && !saved.getReviewNotes().isBlank());
        auditPayload.put("version", saved.getVersion());

        auditEventPublisher.enqueue(eventType, "review-" + saved.getId(), auditPayload);
        return saved;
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
