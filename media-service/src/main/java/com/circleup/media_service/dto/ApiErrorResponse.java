package com.circleup.media_service.dto;

import java.time.Instant;
import java.util.Map;

/**
 * Standardized API error response payload.
 */
public record ApiErrorResponse(
        Instant timestamp,
        int status,
        String error,
        String message,
        Map<String, String> fieldErrors
) {
}
