package com.circleup.media_service.exception;

/**
 * Thrown when a media asset or upload session is in an ineligible lifecycle state for the requested transition.
 */
public class InvalidUploadStateException extends RuntimeException {

    public InvalidUploadStateException(String message) {
        super(message);
    }
}
