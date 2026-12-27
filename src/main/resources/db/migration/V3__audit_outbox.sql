-- PostgreSQL transactional outbox for durable at-least-once Kafka audit publishing
-- Uses short claim/finalize transactions with lease expiry and exponential retry backoff.

CREATE TABLE audit_outbox (
    id              BIGSERIAL PRIMARY KEY,
    event_id        UUID NOT NULL UNIQUE,
    event_type      VARCHAR(64) NOT NULL,
    schema_version  INTEGER NOT NULL DEFAULT 1,
    topic           VARCHAR(128) NOT NULL,
    partition_key   VARCHAR(128) NOT NULL,
    correlation_id  VARCHAR(64) NOT NULL,
    actor           VARCHAR(255) NOT NULL,
    aggregate_id    VARCHAR(128) NOT NULL,
    payload         JSONB NOT NULL,
    status          VARCHAR(32) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'PROCESSING', 'PUBLISHED', 'FAILED')),
    retry_count     INTEGER NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    last_error      VARCHAR(500),
    claimed_at      TIMESTAMP WITH TIME ZONE,
    claimed_by      VARCHAR(128),
    next_attempt_at TIMESTAMP WITH TIME ZONE,
    occurred_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    published_at    TIMESTAMP WITH TIME ZONE
);

CREATE INDEX idx_audit_outbox_pending
    ON audit_outbox (next_attempt_at ASC NULLS FIRST, id ASC)
    WHERE status = 'PENDING';

CREATE INDEX idx_audit_outbox_processing_lease
    ON audit_outbox (claimed_at ASC)
    WHERE status = 'PROCESSING';
