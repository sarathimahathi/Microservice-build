package com.circleup.admin_service.entity;

/**
 * Lifecycle state of an external moderation enforcement command executed for an approved report.
 */
public enum EnforcementExecutionStatus {
    PENDING,
    SUCCEEDED,
    FAILED_RETRYABLE,
    FAILED_TERMINAL,
    NOT_APPLICABLE
}
