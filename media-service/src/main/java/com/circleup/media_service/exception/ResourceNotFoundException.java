package com.circleup.media_service.exception;

/**
 * Thrown when a requested media asset or upload session does not exist.
 */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String message) {
        super(message);
    }
}
