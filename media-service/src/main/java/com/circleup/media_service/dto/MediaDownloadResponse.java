package com.circleup.media_service.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Safe download response containing a short-lived presigned GET URL for an original {@code READY + CLEAN} asset.
 */
public record MediaDownloadResponse(
        UUID mediaAssetId,
        String groupId,
        String originalFilename,
        String contentType,
        Long sizeBytes,
        String downloadUrl,
        long expiresInSeconds,
        Instant expiresAt
) {
}
