package com.circleup.media_service.dto;

import java.time.Instant;

/**
 * Safe per-group storage quota and usage summary.
 * Excludes internal storage keys, bucket names, and database row identifiers.
 */
public record StorageUsageResponse(
        String groupId,
        long quotaLimitBytes,
        long usedBytes,
        long reservedBytes,
        long availableBytes,
        double usedPercentage,
        int assetCount,
        Instant updatedAt
) {
}
