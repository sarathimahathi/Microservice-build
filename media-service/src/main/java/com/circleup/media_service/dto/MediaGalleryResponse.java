package com.circleup.media_service.dto;

import java.util.List;

/**
 * Paginated group gallery response containing only {@code READY} and {@code CLEAN} media items.
 */
public record MediaGalleryResponse(
        String groupId,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext,
        List<MediaGalleryItemResponse> items
) {
}
