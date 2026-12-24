package com.circleup.media_service.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Safe album metadata returned by album creation and group album listings.
 * Excludes internal storage details.
 */
public record AlbumResponse(
        UUID albumId,
        String groupId,
        String name,
        String description,
        String createdBy,
        long mediaCount,
        Instant createdAt,
        Instant updatedAt
) {
}
