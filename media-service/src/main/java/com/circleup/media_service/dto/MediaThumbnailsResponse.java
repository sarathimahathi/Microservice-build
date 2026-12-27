package com.circleup.media_service.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Response listing available {@code READY} thumbnails with bounded presigned GET URLs.
 */
public record MediaThumbnailsResponse(
        UUID mediaAssetId,
        String groupId,
        long expiresInSeconds,
        Instant expiresAt,
        List<MediaThumbnailItemResponse> thumbnails
) {
}
