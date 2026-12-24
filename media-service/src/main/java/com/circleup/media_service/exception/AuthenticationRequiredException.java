package com.circleup.media_service.exception;

/**
 * Thrown when a request lacks verified authenticated actor identity.
 */
public class AuthenticationRequiredException extends RuntimeException {

    public AuthenticationRequiredException(String message) {
        super(message);
    }
}
