package com.circleup.media_service.dto;

import jakarta.validation.constraints.Size;

/**
 * Request payload to update mutable user metadata (caption) on an eligible media asset.
 */
public record UpdateMediaMetadataRequest(
        @Size(max = 500, message = "caption must not exceed 500 characters")
        String caption
) {
}
