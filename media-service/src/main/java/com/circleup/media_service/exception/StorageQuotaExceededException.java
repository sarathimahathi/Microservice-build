package com.circleup.media_service.exception;

/**
 * Thrown when reserving upload bytes would exceed a group's configured storage quota.
 */
public class StorageQuotaExceededException extends RuntimeException {

    public StorageQuotaExceededException(String message) {
        super(message);
    }
}
