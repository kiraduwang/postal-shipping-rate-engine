-- V7: Domain integrity constraints and deterministic pagination indexes.

UPDATE manual_review_queue
SET confidence_score = NULL
WHERE confidence_score IS NOT NULL
  AND (confidence_score < 0.0 OR confidence_score > 1.0);

ALTER TABLE manual_review_queue
    ADD CONSTRAINT chk_review_confidence CHECK (
        confidence_score IS NULL
        OR (confidence_score >= 0.0 AND confidence_score <= 1.0)
    );

ALTER TABLE rate_rules
    ADD CONSTRAINT chk_rate_rule_nonblank_identity CHECK (
        length(btrim(service_code)) > 0
        AND length(btrim(display_name)) > 0
    );

CREATE INDEX idx_audit_log_created_id
    ON audit_log (created_at DESC, id DESC);

CREATE INDEX idx_review_created_id
    ON manual_review_queue (created_at DESC, id DESC);
