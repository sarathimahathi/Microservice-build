package com.circleup.admin_service.exception;

import java.util.UUID;

/**
 * Thrown when synchronous target enforcement fails with a non-retryable terminal error after
 * Admin persisted the moderation decision and recorded FAILED_TERMINAL status.
 */
public class EnforcementExecutionFailedException extends RuntimeException {

    private final UUID reportId;
    private final UUID operationId;
    private final String errorCode;

    public EnforcementExecutionFailedException(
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
