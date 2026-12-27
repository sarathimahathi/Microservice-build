package com.circleup.media_service.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Request payload to initiate a group media upload session.
 * Actor identity is never accepted in the request body and must come from authentication.
 */
public record CreateUploadIntentRequest(
        @NotBlank(message = "originalFilename must not be blank")
        @Size(max = 255, message = "originalFilename must not exceed 255 characters")
        String originalFilename,

        @NotBlank(message = "contentType must not be blank")
        @Size(max = 100, message = "contentType must not exceed 100 characters")
        String contentType,

        @NotNull(message = "expectedSizeBytes must be provided")
        @Positive(message = "expectedSizeBytes must be positive")
        Long expectedSizeBytes,

        @Size(max = 500, message = "caption must not exceed 500 characters")
        String caption
) {
}
