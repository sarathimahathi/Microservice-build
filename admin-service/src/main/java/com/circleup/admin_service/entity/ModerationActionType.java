package com.circleup.admin_service.entity;

/**
 * Moderation actions recorded against a {@link Report}.
 */
public enum ModerationActionType {
    START_REVIEW,
    RELEASE_TO_QUEUE,
    APPROVE_REPORT,
    DISMISS_REPORT,
    CHANGE_PRIORITY
}
