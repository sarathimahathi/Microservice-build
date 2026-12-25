package com.circleup.media_service.dto;

import com.circleup.media_service.entity.ThumbnailVariant;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Safe metadata item for a {@code READY} and {@code CLEAN} asset in a group media gallery.
 */
public record MediaGalleryItemResponse(
        UUID mediaAssetId,
        String groupId,
        String uploadedBy,
        String originalFilename,
        String contentType,
        Long sizeBytes,
        Integer width,
        Integer height,
        String caption,
        Instant createdAt,
        List<ThumbnailVariant> availableThumbnailVariants
) {
}
