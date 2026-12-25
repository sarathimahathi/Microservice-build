-- CircleUp Admin Service transactional enforcement outbox schema

CREATE TABLE outbox_events (
    id UUID PRIMARY KEY,
    event_type VARCHAR(150) NOT NULL,
    schema_version INTEGER NOT NULL DEFAULT 1,
    aggregate_type VARCHAR(100) NOT NULL,
    aggregate_id UUID NOT NULL,
    payload JSONB NOT NULL,
    correlation_id VARCHAR(64),
    retry_count INTEGER NOT NULL DEFAULT 0,
    last_error TEXT,
    next_attempt_at TIMESTAMPTZ,
    locked_until TIMESTAMPTZ,
    claim_token UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMPTZ,
    CONSTRAINT chk_admin_outbox_schema_version CHECK (schema_version > 0),
    CONSTRAINT chk_admin_outbox_retry_count CHECK (retry_count >= 0),
    CONSTRAINT chk_admin_outbox_event_type_not_blank CHECK (char_length(trim(event_type)) > 0),
    CONSTRAINT chk_admin_outbox_aggregate_type_not_blank CHECK (char_length(trim(aggregate_type)) > 0)
);

CREATE INDEX idx_admin_outbox_pending_delivery
    ON outbox_events (next_attempt_at, created_at, id)
    WHERE published_at IS NULL;

CREATE INDEX idx_admin_outbox_aggregate
    ON outbox_events (aggregate_type, aggregate_id, created_at ASC);

CREATE UNIQUE INDEX uq_admin_outbox_aggregate_event_type
    ON outbox_events (aggregate_type, aggregate_id, event_type);
