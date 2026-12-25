package com.circleup.admin_service.exception;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;

/**
 * Standardized JSON error payload shared across security boundary handlers
 * and MVC exception handlers.
 */
@Schema(description = "Sanitized API error response")
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiErrorResponse(
        @Schema(description = "UTC timestamp of the error") Instant timestamp,
        @Schema(description = "HTTP status code", example = "400") int status,
        @Schema(description = "HTTP status reason", example = "Bad Request") String error,
        @Schema(description = "Machine-readable application error code", example = "VALIDATION_FAILED") String code,
        @Schema(description = "Human-readable sanitized message") String message,
        @Schema(description = "Request path", example = "/api/v1/reports") String path,
        @Schema(description = "Request correlation ID", example = "8f91c2a0-4e3b-4c6f-9b2a-1d3e5f7a9b0c") String correlationId,
        @Schema(description = "Optional field validation details") Map<String, String> details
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
