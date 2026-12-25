package com.circleup.media_service.dto;

import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.UploadSessionStatus;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Safe upload-session response returned after initiating a presigned POST upload intent.
 * Returns only the form endpoint, required multipart POST fields, and upload constraints
 * without exposing MinIO secret credentials or storage configuration.
 */
public record UploadIntentResponse(
        UUID uploadSessionId,
        UUID mediaAssetId,
        String groupId,
        UploadSessionStatus status,
        MediaStatus mediaStatus,
        String expectedContentType,
        Long expectedSizeBytes,
        String uploadUrl,
        String uploadMethod,
        Map<String, String> formFields,
        Instant expiresAt,
        Instant createdAt
) {
}
