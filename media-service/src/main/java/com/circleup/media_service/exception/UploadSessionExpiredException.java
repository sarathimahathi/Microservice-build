package com.circleup.media_service.exception;

/**
 * Thrown when an upload session has passed its expiration timestamp and can no longer be completed.
 */
public class UploadSessionExpiredException extends RuntimeException {

    public UploadSessionExpiredException(String message) {
        super(message);
    }
}
