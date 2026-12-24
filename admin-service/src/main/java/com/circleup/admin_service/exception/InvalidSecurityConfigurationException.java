package com.circleup.admin_service.exception;

/**
 * Raised when required security configuration is missing or invalid so the
 * service fails closed rather than silently permitting access.
 */
public class InvalidSecurityConfigurationException extends RuntimeException {

    public InvalidSecurityConfigurationException(String message) {
        super(message);
    }

    public InvalidSecurityConfigurationException(String message, Throwable cause) {
        super(message, cause);
    }
}
