package com.circleup.media_service.exception;

/**
 * Unchecked exception thrown when an object storage operation against MinIO fails.
 */
public class StorageException extends RuntimeException {

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }

    public StorageException(String message) {
        super(message);
    }
}
