package com.circleup.media_service.dto;

import com.circleup.media_service.entity.ThumbnailVariant;
import java.time.Instant;

/**
 * Safe thumbnail variant entry containing dimensions and a short-lived presigned GET URL.
 */
public record MediaThumbnailItemResponse(
        ThumbnailVariant variant,
        String contentType,
        Integer width,
        Integer height,
        Long sizeBytes,
        String url,
        Instant expiresAt
) {
}
