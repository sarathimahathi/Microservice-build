-- =========================================
-- CIRCLEUP - EXPENSE SERVICE
-- V3: Add outbox delivery and correlation metadata
-- =========================================

ALTER TABLE outbox_events
    ADD COLUMN correlation_id VARCHAR(100),
    ADD COLUMN retry_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN last_error TEXT,
    ADD COLUMN next_attempt_at TIMESTAMPTZ,
    ADD COLUMN locked_until TIMESTAMPTZ;

CREATE INDEX idx_outbox_pending_delivery
    ON outbox_events(next_attempt_at, created_at, id)
    WHERE published_at IS NULL;
