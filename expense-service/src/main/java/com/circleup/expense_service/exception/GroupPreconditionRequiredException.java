package com.circleup.expense_service.exception;

/**
 * Thrown when Group Service rejects access with HTTP 428 Precondition Required
 * (for example, when user profile registration is incomplete in Group Service).
 */
public class GroupPreconditionRequiredException extends RuntimeException {

    public GroupPreconditionRequiredException(String message) {
        super(message);
    }

    public GroupPreconditionRequiredException(String message, Throwable cause) {
        super(message, cause);
    }
}
