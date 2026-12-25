package com.circleup.media_service.entity;

/**
 * Recorded processing outcomes for idempotent Admin moderation enforcement events.
 */
public enum ModerationEnforcementOutcome {
    REMOVED,
    ALREADY_TERMINAL,
    ASSET_NOT_FOUND,
    IGNORED_UNSUPPORTED,
    INVALID_TARGET_ID
}
