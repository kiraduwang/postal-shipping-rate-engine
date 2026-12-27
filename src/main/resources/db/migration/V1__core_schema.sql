-- Core relational schema for ShipRule Engine v1
-- Flyway is the single schema owner (spring.jpa.hibernate.ddl-auto=validate)

CREATE TABLE rate_rules (
    id              BIGSERIAL PRIMARY KEY,
    service_code    VARCHAR(64) NOT NULL UNIQUE,
    display_name    VARCHAR(128) NOT NULL,
    base_rate_cents INTEGER NOT NULL CHECK (base_rate_cents >= 0),
    per_ounce_cents INTEGER NOT NULL CHECK (per_ounce_cents >= 0),
    per_zone_cents  INTEGER NOT NULL CHECK (per_zone_cents >= 0),
    max_weight_oz   INTEGER NOT NULL CHECK (max_weight_oz > 0),
    active          BOOLEAN NOT NULL DEFAULT TRUE,
    version         BIGINT NOT NULL DEFAULT 0,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE TABLE postal_zones (
    origin_zip3      CHAR(3) NOT NULL CHECK (origin_zip3 ~ '^[0-9]{3}$'),
    destination_zip3 CHAR(3) NOT NULL CHECK (destination_zip3 ~ '^[0-9]{3}$'),
    postal_zone      SMALLINT NOT NULL CHECK (postal_zone BETWEEN 1 AND 8),
    PRIMARY KEY (origin_zip3, destination_zip3)
);

CREATE TABLE manual_review_queue (
    id               BIGSERIAL PRIMARY KEY,
    raw_payload      TEXT NOT NULL,
    reason           VARCHAR(255) NOT NULL,
    confidence_score DOUBLE PRECISION,
    status           VARCHAR(32) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    correlation_id   VARCHAR(64) NOT NULL,
    reviewed_by      VARCHAR(255),
    reviewed_at      TIMESTAMP WITH TIME ZONE,
    review_notes     VARCHAR(500),
    resolved_payload JSONB,
    version          BIGINT NOT NULL DEFAULT 0,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_manual_review_status_created
    ON manual_review_queue (status, created_at DESC);

CREATE TABLE audit_log (
    id             BIGSERIAL PRIMARY KEY,
    event_id       UUID NOT NULL UNIQUE,
    event_type     VARCHAR(64) NOT NULL,
    schema_version INTEGER NOT NULL DEFAULT 1,
    correlation_id VARCHAR(64) NOT NULL,
    actor          VARCHAR(255) NOT NULL,
    aggregate_id   VARCHAR(128) NOT NULL,
    payload        JSONB NOT NULL,
    occurred_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_audit_log_type_created
    ON audit_log (event_type, created_at DESC);

CREATE INDEX idx_audit_log_correlation
    ON audit_log (correlation_id);
