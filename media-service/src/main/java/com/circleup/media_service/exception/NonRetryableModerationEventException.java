package com.circleup.media_service.exception;

/**
 * Thrown when an incoming Admin moderation Kafka message violates the contract structure
 * (malformed JSON, missing mandatory fields, or invalid UUID identifiers) and must not be
 * retried indefinitely.
 */
public class NonRetryableModerationEventException extends RuntimeException {

    private final String errorCode;

    public NonRetryableModerationEventException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public NonRetryableModerationEventException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
