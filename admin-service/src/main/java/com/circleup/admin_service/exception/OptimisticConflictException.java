package com.circleup.admin_service.exception;

public class OptimisticConflictException extends RuntimeException {

    public OptimisticConflictException(String message) {
        super(message);
    }
}
