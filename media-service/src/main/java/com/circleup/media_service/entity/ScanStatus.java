package com.circleup.media_service.entity;

/**
 * Malware scan lifecycle states for a media asset, matching the CHECK constraint on {@code media_assets.scan_status}.
 */
public enum ScanStatus {
    PENDING,
    SCANNING,
    CLEAN,
    INFECTED,
    FAILED
}
