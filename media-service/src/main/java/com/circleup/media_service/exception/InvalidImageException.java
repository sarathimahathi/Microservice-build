package com.circleup.media_service.exception;

/**
 * Exception thrown when an uploaded image fails size, extension, MIME, magic-byte,
 * dimension, or decoding validation.
 */
public class InvalidImageException extends RuntimeException {

    public enum ErrorCode {
        EMPTY_FILE,
        FILE_TOO_LARGE,
        SIZE_MISMATCH,
        UNSUPPORTED_EXTENSION,
        INVALID_CONTENT_TYPE,
        MAGIC_BYTES_MISMATCH,
        INVALID_DIMENSIONS,
        ANIMATED_IMAGE_NOT_SUPPORTED,
        CORRUPTED_IMAGE
    }

    private final ErrorCode errorCode;

    public InvalidImageException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public InvalidImageException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
