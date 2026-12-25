package com.circleup.media_service.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Safe album detail response containing album metadata and paginated visible media items.
 * Only {@code READY} and {@code CLEAN} media assets are included.
 */
public record AlbumDetailResponse(
        UUID albumId,
        String groupId,
        String name,
        String description,
        String createdBy,
        Instant createdAt,
        Instant updatedAt,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext,
        List<AlbumItemResponse> items
) {
}
