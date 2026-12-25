-- =============================================================================
-- CIRCLEUP - MEDIA SERVICE
-- V3: Add MODERATED_REMOVED asset status and moderation enforcement idempotency
-- =============================================================================

ALTER TABLE media_assets
    DROP CONSTRAINT IF EXISTS media_assets_status_check,
    DROP CONSTRAINT IF EXISTS chk_media_assets_status,
    ADD CONSTRAINT chk_media_assets_status
        CHECK (status IN (
            'PENDING_UPLOAD',
            'UPLOADED',
            'PROCESSING',
            'READY',
            'REJECTED',
            'FAILED_RETRYABLE',
            'EXPIRED',
            'DELETED',
            'MODERATED_REMOVED'
        ));

CREATE TABLE processed_moderation_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id UUID NOT NULL,
    moderation_action_id UUID NOT NULL,
    report_id UUID NOT NULL,
    target_media_id VARCHAR(64) NOT NULL,
    media_asset_id UUID,
    actor_id VARCHAR(100) NOT NULL,
    enforcement_instruction VARCHAR(64) NOT NULL,
    outcome VARCHAR(40) NOT NULL,
    correlation_id VARCHAR(100),
    processed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uq_processed_moderation_event_id UNIQUE (event_id),
    CONSTRAINT uq_processed_moderation_action_id UNIQUE (moderation_action_id),
    CONSTRAINT chk_processed_moderation_target_media_id_not_blank CHECK (char_length(trim(target_media_id)) > 0),
    CONSTRAINT chk_processed_moderation_actor_id_not_blank CHECK (char_length(trim(actor_id)) > 0),
    CONSTRAINT chk_processed_moderation_instruction_not_blank CHECK (char_length(trim(enforcement_instruction)) > 0),
    CONSTRAINT chk_processed_moderation_outcome
        CHECK (outcome IN ('REMOVED', 'ALREADY_TERMINAL', 'ASSET_NOT_FOUND', 'IGNORED_UNSUPPORTED', 'INVALID_TARGET_ID'))
);

CREATE INDEX idx_processed_moderation_report_id
    ON processed_moderation_events (report_id);

CREATE INDEX idx_processed_moderation_media_asset
    ON processed_moderation_events (media_asset_id)
    WHERE media_asset_id IS NOT NULL;

CREATE INDEX idx_processed_moderation_processed_at
    ON processed_moderation_events (processed_at DESC);
