package com.circleup.admin_service.entity;

/**
 * Lifecycle states of a moderation report.
 * {@link #APPROVED} and {@link #DISMISSED} are terminal states.
 */
public enum ReportStatus {
    PENDING,
    UNDER_REVIEW,
    APPROVED,
    DISMISSED;

    public boolean isActive() {
        return this == PENDING || this == UNDER_REVIEW;
    }

    public boolean isTerminal() {
        return this == APPROVED || this == DISMISSED;
    }
}
