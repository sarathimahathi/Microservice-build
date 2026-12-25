package com.circleup.media_service.dto;

import java.util.List;

/**
 * Paginated list of albums belonging to a group.
 */
public record AlbumListResponse(
        String groupId,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext,
        List<AlbumResponse> albums
) {
}
