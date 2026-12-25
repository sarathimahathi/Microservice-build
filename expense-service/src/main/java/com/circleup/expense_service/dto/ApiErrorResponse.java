package com.circleup.expense_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.Map;

@Schema(description = "Standard JSON error payload returned by GlobalExceptionHandler")
public class ApiErrorResponse {

    @Schema(description = "UTC timestamp when the error occurred", example = "2026-12-24T01:00:00Z")
    private Instant timestamp;

    @Schema(description = "HTTP status code", example = "400")
    private Integer status;

    @Schema(description = "HTTP status reason phrase", example = "Bad Request")
    private String error;

    @Schema(description = "Safe human-readable error description", example = "Request validation failed")
    private String message;

    @Schema(
            description = "Optional per-field validation errors present on DTO validation failures",
            nullable = true,
            example = "{\"description\":\"must not be blank\",\"amountMinor\":\"must be greater than 0\"}"
    )
    private Map<String, String> fieldErrors;

    public Instant getTimestamp() {
        return timestamp;
    }

    public Integer getStatus() {
        return status;
    }

    public String getError() {
        return error;
    }

    public String getMessage() {
        return message;
    }

    public Map<String, String> getFieldErrors() {
        return fieldErrors;
    }
}
