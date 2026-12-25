-- =========================================
-- CIRCLEUP - EXPENSE SERVICE
-- V4: Add outbox claim token for ownership protection
-- =========================================

ALTER TABLE outbox_events
    ADD COLUMN claim_token UUID;
