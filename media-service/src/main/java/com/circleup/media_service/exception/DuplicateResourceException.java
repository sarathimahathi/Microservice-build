package com.circleup.media_service.exception;

/**
 * Thrown when creating an album or album association violates uniqueness constraints.
 */
public class DuplicateResourceException extends RuntimeException {

    public DuplicateResourceException(String message) {
        super(message);
    }
}
