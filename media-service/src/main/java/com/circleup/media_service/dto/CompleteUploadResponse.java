package com.circleup.media_service.dto;

import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.UploadSessionStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * Safe response returned after verifying and completing an uploaded media object.
 * Never exposes internal bucket names, opaque object keys, or storage credentials.
 */
public record CompleteUploadResponse(
        UUID mediaAssetId,
        UUID uploadSessionId,
        String groupId,
        MediaStatus mediaStatus,
        ScanStatus scanStatus,
        UploadSessionStatus uploadSessionStatus,
        String contentType,
        Long sizeBytes,
        String checksumSha256,
        Instant completedAt,
        Instant updatedAt
) {
}
