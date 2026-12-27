package com.circleup.admin_service.exception;

import com.circleup.admin_service.config.CorrelationIdSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Centralized REST exception mapper returning sanitized {@link ApiErrorResponse}
 * payloads without leaking stack traces, SQL details, tokens, or internal details.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiErrorResponse> handleAuthenticationException(
            AuthenticationException ex,
            HttpServletRequest request
    ) {
        log.warn("Authentication rejected for path={}: {}", request.getRequestURI(), ex.getClass().getSimpleName());
        return build(
                HttpStatus.UNAUTHORIZED,
                "AUTHENTICATION_REQUIRED",
                "Authentication is required or the supplied credentials are invalid.",
                request,
                null
        );
    }

    @ExceptionHandler({AuthorizationDeniedException.class, AccessDeniedException.class})
    public ResponseEntity<ApiErrorResponse> handleAccessDeniedException(
            Exception ex,
            HttpServletRequest request
    ) {
        log.warn("Access denied for path={}: {}", request.getRequestURI(), ex.getClass().getSimpleName());
        return build(
                HttpStatus.FORBIDDEN,
                "ACCESS_DENIED",
                "You do not have permission to access this resource.",
                request,
                null
        );
    }

    @ExceptionHandler(SelfModerationNotAllowedException.class)
    public ResponseEntity<ApiErrorResponse> handleSelfModeration(
            SelfModerationNotAllowedException ex,
            HttpServletRequest request
    ) {
        log.warn("Self-moderation blocked on path={}", request.getRequestURI());
        return build(
                HttpStatus.FORBIDDEN,
                "SELF_MODERATION_NOT_ALLOWED",
                ex.getMessage(),
                request,
                null
        );
    }

    @ExceptionHandler(ReportNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleReportNotFound(
            ReportNotFoundException ex,
            HttpServletRequest request
    ) {
        return build(
                HttpStatus.NOT_FOUND,
                "REPORT_NOT_FOUND",
                ex.getMessage(),
                request,
                null
        );
    }

    @ExceptionHandler(DuplicateReportException.class)
    public ResponseEntity<ApiErrorResponse> handleDuplicateReport(
            DuplicateReportException ex,
            HttpServletRequest request
    ) {
        return build(
                HttpStatus.CONFLICT,
                "DUPLICATE_ACTIVE_REPORT",
                ex.getMessage(),
                request,
                null
        );
    }

    @ExceptionHandler(InvalidReportStateTransitionException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidTransition(
            InvalidReportStateTransitionException ex,
            HttpServletRequest request
    ) {
        return build(
                HttpStatus.CONFLICT,
                "INVALID_REPORT_TRANSITION",
                ex.getMessage(),
                request,
                null
        );
    }

    @ExceptionHandler({OptimisticConflictException.class, OptimisticLockingFailureException.class})
    public ResponseEntity<ApiErrorResponse> handleOptimisticConflict(
            Exception ex,
            HttpServletRequest request
    ) {
        log.warn("Concurrent modification conflict on path={}", request.getRequestURI());
        return build(
                HttpStatus.CONFLICT,
                "CONCURRENT_MODIFICATION",
                "The report was modified concurrently by another administrator. Refresh and retry.",
                request,
                null
        );
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleDataIntegrity(
            DataIntegrityViolationException ex,
            HttpServletRequest request
    ) {
        log.warn("Data integrity conflict on path={}: {}", request.getRequestURI(), ex.getClass().getSimpleName());
        return build(
                HttpStatus.CONFLICT,
                "DATA_CONFLICT",
                "The request conflicts with the current resource state.",
                request,
                null
        );
    }

    @ExceptionHandler(InvalidSecurityConfigurationException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidSecurityConfig(
            InvalidSecurityConfigurationException ex,
            HttpServletRequest request
    ) {
        log.error("Security configuration error on path={}: {}", request.getRequestURI(), ex.getMessage());
        return build(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "SECURITY_CONFIGURATION_ERROR",
                "Authentication service is unavailable due to an internal configuration error.",
                request,
                null
        );
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(
            MethodArgumentNotValidException ex,
            HttpServletRequest request
    ) {
        Map<String, String> details = new LinkedHashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            details.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage());
        }
        return build(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_FAILED",
                "Request validation failed.",
                request,
                details
        );
    }

    @ExceptionHandler({
            HandlerMethodValidationException.class,
            ConstraintViolationException.class,
            HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class,
            IllegalArgumentException.class
    })
    public ResponseEntity<ApiErrorResponse> handleBadRequest(
            Exception ex,
            HttpServletRequest request
    ) {
        log.debug("Malformed request on path={}: {}", request.getRequestURI(), ex.getClass().getSimpleName());
        return build(
                HttpStatus.BAD_REQUEST,
                "INVALID_REQUEST",
                "The request could not be parsed or contains invalid parameters.",
                request,
                null
        );
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex,
            HttpServletRequest request
    ) {
        return build(
                HttpStatus.METHOD_NOT_ALLOWED,
                "METHOD_NOT_ALLOWED",
                "HTTP method is not supported for this endpoint.",
                request,
                null
        );
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNotFound(
            NoResourceFoundException ex,
            HttpServletRequest request
    ) {
        return build(
                HttpStatus.NOT_FOUND,
                "RESOURCE_NOT_FOUND",
                "The requested resource was not found.",
                request,
                null
        );
    }

    @ExceptionHandler(EnforcementTargetUnavailableException.class)
    public ResponseEntity<ApiErrorResponse> handleEnforcementTargetUnavailable(
            EnforcementTargetUnavailableException ex,
            HttpServletRequest request
    ) {
        Map<String, String> details = new LinkedHashMap<>();
        if (ex.getReportId() != null) {
            details.put("reportId", ex.getReportId().toString());
        }
        if (ex.getOperationId() != null) {
            details.put("operationId", ex.getOperationId().toString());
        }
        if (ex.getErrorCode() != null) {
            details.put("upstreamErrorCode", ex.getErrorCode());
        }
        return build(
                HttpStatus.SERVICE_UNAVAILABLE,
                "ENFORCEMENT_TARGET_UNAVAILABLE",
                ex.getMessage(),
                request,
                details.isEmpty() ? null : details
        );
    }

    @ExceptionHandler(EnforcementExecutionFailedException.class)
    public ResponseEntity<ApiErrorResponse> handleEnforcementExecutionFailed(
            EnforcementExecutionFailedException ex,
            HttpServletRequest request
    ) {
        Map<String, String> details = new LinkedHashMap<>();
        if (ex.getReportId() != null) {
            details.put("reportId", ex.getReportId().toString());
        }
        if (ex.getOperationId() != null) {
            details.put("operationId", ex.getOperationId().toString());
        }
        if (ex.getErrorCode() != null) {
            details.put("upstreamErrorCode", ex.getErrorCode());
        }
        return build(
                HttpStatus.BAD_GATEWAY,
                "ENFORCEMENT_EXECUTION_FAILED",
                ex.getMessage(),
                request,
                details.isEmpty() ? null : details
        );
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(
            Exception ex,
            HttpServletRequest request
    ) {
        log.error("Unhandled exception on path={}", request.getRequestURI(), ex);
        return build(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "INTERNAL_ERROR",
                "An unexpected internal error occurred.",
                request,
                null
        );
    }

    private static ResponseEntity<ApiErrorResponse> build(
            HttpStatus status,
            String code,
            String message,
            HttpServletRequest request,
            Map<String, String> details
    ) {
        ApiErrorResponse body = ApiErrorResponse.of(
                status.value(),
                status.getReasonPhrase(),
                code,
                message,
                request.getRequestURI(),
                CorrelationIdSupport.currentCorrelationId(request),
                details
        );
        return ResponseEntity.status(status).body(body);
    }
}
