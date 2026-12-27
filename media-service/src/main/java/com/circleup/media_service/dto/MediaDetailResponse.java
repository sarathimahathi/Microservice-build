package com.circleup.media_service.dto;

import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.ThumbnailVariant;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Safe metadata response for a single {@code READY} and {@code CLEAN} media asset.
 * Excludes object keys, bucket names, internal errors, and storage credentials.
 */
public record MediaDetailResponse(
        UUID mediaAssetId,
        String groupId,
        String uploadedBy,
        String originalFilename,
        String contentType,
        Long sizeBytes,
        Integer width,
        Integer height,
        String caption,
        String checksumSha256,
        MediaStatus status,
        ScanStatus scanStatus,
        Instant createdAt,
        Instant updatedAt,
        List<ThumbnailVariant> availableThumbnailVariants
) {
}
