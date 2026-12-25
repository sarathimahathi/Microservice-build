-- =============================================================================
-- CIRCLEUP - MEDIA SERVICE
-- V1: Create initial PostgreSQL media schema
-- =============================================================================

-- 1. MEDIA ASSETS
-- Stores metadata and opaque MinIO object keys for uploaded photos/media.
-- group_id and uploaded_by reference external services (Group / Identity) without FKs.
CREATE TABLE media_assets (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    group_id VARCHAR(100) NOT NULL,
    uploaded_by VARCHAR(100) NOT NULL,
    object_key VARCHAR(512) NOT NULL,
    bucket_name VARCHAR(100) NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    content_type VARCHAR(100) NOT NULL,
    size_bytes BIGINT NOT NULL CHECK (size_bytes > 0),
    checksum_sha256 VARCHAR(64),
    width INTEGER CHECK (width IS NULL OR width > 0),
    height INTEGER CHECK (height IS NULL OR height > 0),
    caption VARCHAR(500),
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING_UPLOAD'
        CHECK (status IN ('PENDING_UPLOAD', 'UPLOADED', 'PROCESSING', 'READY', 'REJECTED', 'FAILED_RETRYABLE', 'EXPIRED', 'DELETED')),
    processing_error TEXT,
    retry_count INTEGER NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,

    CONSTRAINT uq_media_assets_object_key UNIQUE (object_key)
);

-- 2. UPLOAD SESSIONS
-- Orchestrates upload lifecycle, quota reservation, retries, and expiry.
CREATE TABLE upload_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    media_asset_id UUID NOT NULL REFERENCES media_assets(id),
    group_id VARCHAR(100) NOT NULL,
    user_id VARCHAR(100) NOT NULL,
    object_key VARCHAR(512) NOT NULL,
    expected_content_type VARCHAR(100) NOT NULL,
    expected_size_bytes BIGINT NOT NULL CHECK (expected_size_bytes > 0),
    reserved_bytes BIGINT NOT NULL CHECK (reserved_bytes >= 0),
    status VARCHAR(30) NOT NULL DEFAULT 'INITIATED'
        CHECK (status IN ('INITIATED', 'UPLOADING', 'COMPLETED', 'FAILED', 'EXPIRED', 'CANCELLED')),
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    last_error TEXT,
    expires_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 3. ALBUMS
-- Organizes group media into named albums.
CREATE TABLE albums (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    group_id VARCHAR(100) NOT NULL,
    name VARCHAR(120) NOT NULL,
    description VARCHAR(500),
    cover_media_id UUID REFERENCES media_assets(id) ON DELETE SET NULL,
    created_by VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uq_albums_group_name UNIQUE (group_id, name)
);

-- 4. ALBUM ITEMS
-- Associates media assets with albums while preventing duplicate entries.
CREATE TABLE album_items (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    album_id UUID NOT NULL REFERENCES albums(id) ON DELETE CASCADE,
    media_asset_id UUID NOT NULL REFERENCES media_assets(id) ON DELETE CASCADE,
    added_by VARCHAR(100) NOT NULL,
    sort_order INTEGER NOT NULL DEFAULT 0 CHECK (sort_order >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uq_album_items_album_media UNIQUE (album_id, media_asset_id)
);

-- 5. MEDIA THUMBNAILS
-- Tracks generated thumbnail variants and processing status in MinIO.
CREATE TABLE media_thumbnails (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    media_asset_id UUID NOT NULL REFERENCES media_assets(id) ON DELETE CASCADE,
    variant VARCHAR(30) NOT NULL
        CHECK (variant IN ('SMALL', 'MEDIUM', 'LARGE')),
    object_key VARCHAR(512) NOT NULL,
    bucket_name VARCHAR(100) NOT NULL,
    content_type VARCHAR(100) NOT NULL,
    width INTEGER NOT NULL CHECK (width > 0),
    height INTEGER NOT NULL CHECK (height > 0),
    size_bytes BIGINT NOT NULL CHECK (size_bytes > 0),
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'PROCESSING', 'READY', 'FAILED')),
    retry_count INTEGER NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uq_media_thumbnails_object_key UNIQUE (object_key),
    CONSTRAINT uq_media_thumbnails_asset_variant UNIQUE (media_asset_id, variant)
);

-- 6. STORAGE USAGE
-- Tracks per-group quota limits, committed usage, and active upload reservations.
CREATE TABLE storage_usage (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    group_id VARCHAR(100) NOT NULL,
    quota_limit_bytes BIGINT NOT NULL DEFAULT 1073741824 CHECK (quota_limit_bytes >= 0),
    used_bytes BIGINT NOT NULL DEFAULT 0 CHECK (used_bytes >= 0),
    reserved_bytes BIGINT NOT NULL DEFAULT 0 CHECK (reserved_bytes >= 0),
    asset_count INTEGER NOT NULL DEFAULT 0 CHECK (asset_count >= 0),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uq_storage_usage_group_id UNIQUE (group_id),
    CONSTRAINT chk_storage_usage_within_quota CHECK (used_bytes + reserved_bytes <= quota_limit_bytes)
);

-- 7. MEDIA AUDIT LOG
-- Append-only audit trail for media, album, and quota actions.
CREATE TABLE media_audit_log (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    group_id VARCHAR(100),
    actor_user_id VARCHAR(100) NOT NULL,
    action VARCHAR(100) NOT NULL,
    target_type VARCHAR(50) NOT NULL,
    target_id UUID NOT NULL,
    reason TEXT,
    metadata JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 8. OUTBOX EVENTS
-- Transactional outbox for reliable asynchronous domain event publishing.
CREATE TABLE outbox_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_type VARCHAR(150) NOT NULL,
    aggregate_type VARCHAR(100) NOT NULL,
    aggregate_id UUID NOT NULL,
    schema_version INTEGER NOT NULL DEFAULT 1 CHECK (schema_version > 0),
    payload JSONB NOT NULL,
    correlation_id VARCHAR(100),
    retry_count INTEGER NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    last_error TEXT,
    next_attempt_at TIMESTAMPTZ,
    locked_until TIMESTAMPTZ,
    claim_token UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMPTZ
);

-- =============================================================================
-- INDEXES
-- =============================================================================

-- media_assets
CREATE INDEX idx_media_assets_group_status_created
    ON media_assets(group_id, status, created_at DESC);

CREATE INDEX idx_media_assets_uploaded_by
    ON media_assets(uploaded_by);

CREATE INDEX idx_media_assets_status
    ON media_assets(status);

-- upload_sessions
CREATE UNIQUE INDEX uq_upload_sessions_active_asset
    ON upload_sessions(media_asset_id)
    WHERE status IN ('INITIATED', 'UPLOADING');

CREATE INDEX idx_upload_sessions_group_user
    ON upload_sessions(group_id, user_id);

CREATE INDEX idx_upload_sessions_expires_at
    ON upload_sessions(expires_at)
    WHERE status IN ('INITIATED', 'UPLOADING');

-- albums
CREATE INDEX idx_albums_group_created
    ON albums(group_id, created_at DESC);

-- album_items
CREATE INDEX idx_album_items_album_sort
    ON album_items(album_id, sort_order, created_at);

CREATE INDEX idx_album_items_media_asset
    ON album_items(media_asset_id);

-- media_thumbnails
CREATE INDEX idx_media_thumbnails_media_asset
    ON media_thumbnails(media_asset_id);

CREATE INDEX idx_media_thumbnails_pending_failed
    ON media_thumbnails(status)
    WHERE status IN ('PENDING', 'FAILED');

-- media_audit_log
CREATE INDEX idx_media_audit_log_group_created
    ON media_audit_log(group_id, created_at DESC);

CREATE INDEX idx_media_audit_log_actor
    ON media_audit_log(actor_user_id);

CREATE INDEX idx_media_audit_log_target
    ON media_audit_log(target_type, target_id);

-- outbox_events
CREATE INDEX idx_outbox_pending_delivery
    ON outbox_events(next_attempt_at, created_at, id)
    WHERE published_at IS NULL;

CREATE INDEX idx_outbox_aggregate
    ON outbox_events(aggregate_type, aggregate_id);
