package com.circleup.media_service.exception;

/**
 * Thrown when the expected uploaded object cannot be found in private MinIO storage.
 */
public class UploadedObjectNotFoundException extends RuntimeException {

    public UploadedObjectNotFoundException(String message) {
        super(message);
    }
}
