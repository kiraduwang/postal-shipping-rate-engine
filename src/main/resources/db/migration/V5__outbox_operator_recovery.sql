-- V5: Outbox operator recovery metadata, state invariants, and failed-event index.

-- Normalize any legacy inconsistent rows before tightening invariants.
UPDATE audit_outbox
SET claimed_at = NULL,
    claimed_by = NULL
WHERE status <> 'PROCESSING'
  AND (claimed_at IS NOT NULL OR claimed_by IS NOT NULL);

UPDATE audit_outbox
SET status = 'PENDING',
    claimed_at = NULL,
    claimed_by = NULL
WHERE status = 'PROCESSING'
  AND (claimed_at IS NULL OR claimed_by IS NULL);

UPDATE audit_outbox
SET published_at = COALESCE(published_at, created_at)
WHERE status = 'PUBLISHED'
  AND published_at IS NULL;

UPDATE audit_outbox
SET published_at = NULL
WHERE status <> 'PUBLISHED'
  AND published_at IS NOT NULL;

ALTER TABLE audit_outbox
    ADD COLUMN replay_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN last_replayed_at TIMESTAMPTZ,
    ADD COLUMN last_replayed_by VARCHAR(255);

ALTER TABLE audit_outbox
    ADD CONSTRAINT chk_outbox_replay_count CHECK (replay_count >= 0),
    ADD CONSTRAINT chk_outbox_claim_state CHECK (
        (status = 'PROCESSING' AND claimed_at IS NOT NULL AND claimed_by IS NOT NULL)
        OR (status <> 'PROCESSING' AND claimed_at IS NULL AND claimed_by IS NULL)
    ),
    ADD CONSTRAINT chk_outbox_published_state CHECK (
        (status = 'PUBLISHED' AND published_at IS NOT NULL)
        OR (status <> 'PUBLISHED' AND published_at IS NULL)
    );

CREATE INDEX idx_outbox_failed_id
    ON audit_outbox (id DESC)
    WHERE status = 'FAILED';

CREATE INDEX idx_outbox_created_id
    ON audit_outbox (created_at DESC, id DESC);
