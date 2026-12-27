package com.circleup.media_service.exception;

/**
 * Thrown when an authenticated actor is not authorized to access or upload to a group.
 */
public class GroupAccessDeniedException extends RuntimeException {

    public GroupAccessDeniedException(String message) {
        super(message);
    }
}
