package com.circleup.media_service.entity;

/**
 * Lifecycle states for a media asset, matching the CHECK constraint on {@code media_assets.status}.
 */
public enum MediaStatus {
    PENDING_UPLOAD,
    UPLOADED,
    PROCESSING,
    READY,
    REJECTED,
    FAILED_RETRYABLE,
    EXPIRED,
    DELETED,
    MODERATED_REMOVED
}
