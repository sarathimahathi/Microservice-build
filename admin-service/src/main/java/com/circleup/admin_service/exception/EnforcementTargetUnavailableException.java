package com.circleup.admin_service.exception;

import java.util.UUID;

/**
 * Thrown when synchronous target enforcement failed due to transient unavailability or deadline
 * exhaustion after the Admin moderation decision and FAILED_RETRYABLE execution record were safely persisted.
 */
public class EnforcementTargetUnavailableException extends RuntimeException {

    private final UUID reportId;
    private final UUID operationId;
    private final String errorCode;

    public EnforcementTargetUnavailableException(
            UUID reportId,
            UUID operationId,
            String errorCode,
            String message
    ) {
        super(message);
        this.reportId = reportId;
        this.operationId = operationId;
        this.errorCode = errorCode;
    }

    public UUID getReportId() {
        return reportId;
    }

    public UUID getOperationId() {
        return operationId;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
