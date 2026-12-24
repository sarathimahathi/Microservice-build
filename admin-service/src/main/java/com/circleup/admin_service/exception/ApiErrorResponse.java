package com.circleup.admin_service.exception;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.Map;

/**
 * Standardized JSON error payload shared across security boundary handlers
 * and MVC exception handlers.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiErrorResponse(
        Instant timestamp,
        int status,
        String error,
        String code,
        String message,
        String path,
        String correlationId,
        Map<String, String> details
) {

    public static ApiErrorResponse of(
            int status,
            String error,
            String code,
            String message,
            String path,
            String correlationId
    ) {
        return new ApiErrorResponse(
                Instant.now(),
                status,
                error,
                code,
                message,
                path,
                correlationId,
                null
        );
    }

    public static ApiErrorResponse of(
            int status,
            String error,
            String code,
            String message,
            String path,
            String correlationId,
            Map<String, String> details
    ) {
        return new ApiErrorResponse(
                Instant.now(),
                status,
                error,
                code,
                message,
                path,
                correlationId,
                details
        );
    }
}
