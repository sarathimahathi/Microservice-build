package com.circleup.media_service.entity;

/**
 * Lifecycle states for an upload session, matching the CHECK constraint on {@code upload_sessions.status}.
 */
public enum UploadSessionStatus {
    INITIATED,
    UPLOADING,
    COMPLETED,
    FAILED,
    EXPIRED,
    CANCELLED
}
