package com.circleup.admin_service.exception;

public class SelfModerationNotAllowedException extends RuntimeException {

    public SelfModerationNotAllowedException(String message) {
        super(message);
    }
}
