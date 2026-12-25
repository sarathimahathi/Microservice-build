package com.circleup.media_service.exception;

/**
 * Thrown when the external Group Service authorization integration is unavailable or not yet configured.
 */
public class AuthorizationServiceException extends RuntimeException {

    public AuthorizationServiceException(String message) {
        super(message);
    }

    public AuthorizationServiceException(String message, Throwable cause) {
        super(message, cause);
    }
}
