-- =========================================
-- CIRCLEUP - EXPENSE SERVICE
-- V5: Create idempotency_keys table
-- =========================================

CREATE TABLE idempotency_keys (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    idempotency_key VARCHAR(128) NOT NULL,
    endpoint VARCHAR(255) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    response_status INTEGER NOT NULL,
    response_body JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uq_idempotency_key_endpoint UNIQUE (idempotency_key, endpoint)
);

CREATE INDEX idx_idempotency_keys_created_at
    ON idempotency_keys (created_at);
