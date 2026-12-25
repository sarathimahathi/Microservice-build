package com.circleup.media_service.entity;

/**
 * Processing states for generated thumbnails, matching the CHECK constraint on {@code media_thumbnails.status}.
 */
public enum ThumbnailStatus {
    PENDING,
    PROCESSING,
    READY,
    FAILED
}
