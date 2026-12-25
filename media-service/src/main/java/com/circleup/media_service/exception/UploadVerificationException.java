package com.circleup.media_service.exception;

/**
 * Thrown when an uploaded MinIO object fails size or MIME metadata verification.
 */
public class UploadVerificationException extends RuntimeException {

    public UploadVerificationException(String message) {
        super(message);
    }
}
