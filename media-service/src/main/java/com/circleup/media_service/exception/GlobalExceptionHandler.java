package com.circleup.media_service.exception;

import com.circleup.media_service.dto.ApiErrorResponse;
import com.circleup.media_service.exception.InvalidImageException.ErrorCode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Translates domain, validation, security, and storage exceptions into consistent API responses
 * without leaking stack traces, object keys, signed URLs, or credentials.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(AuthenticationRequiredException.class)
    public ResponseEntity<ApiErrorResponse> handleUnauthorized(AuthenticationRequiredException ex) {
        return build(HttpStatus.UNAUTHORIZED, "Unauthorized", ex.getMessage(), Map.of());
    }

    @ExceptionHandler(GroupAccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleForbidden(GroupAccessDeniedException ex) {
        return build(HttpStatus.FORBIDDEN, "Forbidden", ex.getMessage(), Map.of());
    }

    @ExceptionHandler(GroupPreconditionRequiredException.class)
    public ResponseEntity<ApiErrorResponse> handlePreconditionRequired(GroupPreconditionRequiredException ex) {
        return build(HttpStatus.PRECONDITION_REQUIRED, "Precondition Required", ex.getMessage(), Map.of());
    }

    @ExceptionHandler(AuthorizationServiceException.class)
    public ResponseEntity<ApiErrorResponse> handleAuthorizationUnavailable(AuthorizationServiceException ex) {
        log.warn("Authorization check unavailable: {}", ex.getMessage());
        return build(HttpStatus.SERVICE_UNAVAILABLE, "Service Unavailable", ex.getMessage(), Map.of());
    }

    @ExceptionHandler({ResourceNotFoundException.class, UploadedObjectNotFoundException.class})
    public ResponseEntity<ApiErrorResponse> handleNotFound(RuntimeException ex) {
        return build(HttpStatus.NOT_FOUND, "Not Found", ex.getMessage(), Map.of());
    }

    @ExceptionHandler(UploadSessionExpiredException.class)
    public ResponseEntity<ApiErrorResponse> handleExpired(UploadSessionExpiredException ex) {
        return build(HttpStatus.GONE, "Gone", ex.getMessage(), Map.of());
    }

    @ExceptionHandler({InvalidUploadStateException.class, DuplicateResourceException.class})
    public ResponseEntity<ApiErrorResponse> handleConflictDomainErrors(RuntimeException ex) {
        return build(HttpStatus.CONFLICT, "Conflict", ex.getMessage(), Map.of());
    }

    @ExceptionHandler(UploadVerificationException.class)
    public ResponseEntity<ApiErrorResponse> handleVerificationFailure(UploadVerificationException ex) {
        return build(HttpStatus.BAD_REQUEST, "Upload Verification Failed", ex.getMessage(), Map.of());
    }

    @ExceptionHandler(StorageQuotaExceededException.class)
    public ResponseEntity<ApiErrorResponse> handleQuotaExceeded(StorageQuotaExceededException ex) {
        return build(HttpStatus.CONFLICT, "Quota Exceeded", ex.getMessage(), Map.of());
    }

    @ExceptionHandler({OptimisticLockingFailureException.class, PessimisticLockingFailureException.class})
    public ResponseEntity<ApiErrorResponse> handleConcurrencyConflict(Exception ex) {
        log.warn("Concurrent quota or resource lock conflict: {}", ex.getClass().getSimpleName());
        return build(
                HttpStatus.CONFLICT,
                "Conflict",
                "Concurrent upload update conflict; please retry",
                Map.of()
        );
    }

    @ExceptionHandler(InvalidImageException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidImage(InvalidImageException ex) {
        HttpStatus status = ex.getErrorCode() == ErrorCode.FILE_TOO_LARGE
                ? HttpStatus.valueOf(413)
                : HttpStatus.BAD_REQUEST;
        return build(status, status.getReasonPhrase(), ex.getMessage(), Map.of());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage());
        }
        return build(HttpStatus.BAD_REQUEST, "Validation Failed", "Request validation failed", fieldErrors);
    }

    @ExceptionHandler({
        IllegalArgumentException.class,
        HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<ApiErrorResponse> handleBadRequest(Exception ex) {
        String message = switch (ex) {
            case HttpMessageNotReadableException ignored -> "Malformed or unreadable JSON request body";
            case MethodArgumentTypeMismatchException mismatch ->
                    "Invalid value for parameter '" + mismatch.getName() + "'";
            default -> ex.getMessage();
        };
        return build(HttpStatus.BAD_REQUEST, "Bad Request", message, Map.of());
    }

    @ExceptionHandler(StorageException.class)
    public ResponseEntity<ApiErrorResponse> handleStorageError(StorageException ex) {
        String causeName = ex.getCause() != null ? ex.getCause().getClass().getSimpleName() : "none";
        log.error("Object storage operation failed (cause={})", causeName);
        return build(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Storage Unavailable",
                "Unable to prepare media upload storage at this time",
                Map.of()
        );
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception ex) {
        log.error("Unhandled media-service exception: {}", ex.getClass().getSimpleName(), ex);
        return build(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Internal Server Error",
                "An unexpected error occurred",
                Map.of()
        );
    }

    private ResponseEntity<ApiErrorResponse> build(
            HttpStatus status,
            String error,
            String message,
            Map<String, String> fieldErrors
    ) {
        ApiErrorResponse body = new ApiErrorResponse(
                Instant.now(),
                status.value(),
                error,
                message,
                fieldErrors
        );
        return ResponseEntity.status(status).body(body);
    }
}
