package com.circleup.media_service.dto;

import com.circleup.media_service.entity.ThumbnailVariant;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Safe representation of a {@code READY} and {@code CLEAN} media asset inside an album.
 * Excludes object keys, bucket names, and storage credentials.
 */
public record AlbumItemResponse(
        UUID mediaAssetId,
        String uploadedBy,
        String originalFilename,
        String contentType,
        Long sizeBytes,
        Integer width,
        Integer height,
        String caption,
        Integer sortOrder,
        String addedBy,
        Instant addedAt,
        Instant mediaCreatedAt,
        List<ThumbnailVariant> availableThumbnailVariants
) {
}
