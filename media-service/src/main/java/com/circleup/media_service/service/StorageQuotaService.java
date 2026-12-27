package com.circleup.media_service.service;

import com.circleup.media_service.dto.StorageUsageResponse;
import com.circleup.media_service.entity.StorageUsage;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.StorageQuotaExceededException;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.security.ActorIdentityValidator;
import com.circleup.media_service.security.GroupAuthorizationClient;
import com.circleup.media_service.security.GroupAuthorizationContract.GroupMediaLimits;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Single authoritative service for per-group storage quota accounting:
 * read-only usage queries, upload reservation under pessimistic locking,
 * upload-completion reconciliation, and reservation release.
 *
 * <p>Quota limit adjustments remain an internal/operational responsibility because the current
 * authorization boundary does not expose an administrative quota-management role.
 */
@Service
public class StorageQuotaService {

    private static final int MAX_GROUP_ID_LENGTH = 100;
    private static final Pattern SAFE_GROUP_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]+$");

    private final StorageUsageRepository storageUsageRepository;
    private final GroupAuthorizationClient groupAuthorizationClient;
    private final Clock clock;

    public StorageQuotaService(
            StorageUsageRepository storageUsageRepository,
            GroupAuthorizationClient groupAuthorizationClient,
            Clock clock
    ) {
        this.storageUsageRepository = storageUsageRepository;
        this.groupAuthorizationClient = groupAuthorizationClient;
        this.clock = clock;
    }

    /**
     * Returns current storage quota and usage statistics for an authorized group reader
     * without mutating database state when no {@link StorageUsage} row exists yet.
     */
    @Transactional(readOnly = true)
    public StorageUsageResponse getGroupStorageUsage(String groupId, String actorUserId) {
        String normalizedActorId = ActorIdentityValidator.validateAndNormalize(actorUserId);
        String normalizedGroupId = validateGroupId(groupId);

        if (groupAuthorizationClient == null) {
            throw new AuthorizationServiceException("Group authorization integration is not yet configured");
        }
        groupAuthorizationClient.verifyReadPermission(normalizedGroupId, normalizedActorId);
        GroupMediaLimits limits = groupAuthorizationClient.getResolvedMediaLimits(normalizedGroupId);
        Long overrideLimit = limits != null ? limits.maxStorageBytes() : null;

        return storageUsageRepository.findByGroupId(normalizedGroupId)
                .map(usage -> toResponse(normalizedGroupId, usage, overrideLimit))
                .orElseGet(() -> {
                    long effectiveLimit = overrideLimit != null ? Math.max(0L, overrideLimit) : StorageUsage.DEFAULT_QUOTA_LIMIT_BYTES;
                    return new StorageUsageResponse(
                            normalizedGroupId,
                            effectiveLimit,
                            0L,
                            0L,
                            effectiveLimit,
                            0.0,
                            0,
                            null
                    );
                });
    }

    /**
     * Ensures the group quota row exists, acquires a PostgreSQL {@code SELECT ... FOR UPDATE} lock,
     * checks remaining capacity, and reserves {@code requestedBytes}.
     */
    @Transactional
    public void reserveQuota(String groupId, long requestedBytes, Instant now) {
        reserveQuota(groupId, requestedBytes, null, now);
    }

    @Transactional
    public void reserveQuota(String groupId, long requestedBytes, Long maxStorageBytesOverride, Instant now) {
        String normalizedGroupId = validateGroupId(groupId);
        if (requestedBytes <= 0L) {
            throw new IllegalArgumentException("requestedBytes must be positive");
        }
        Instant effectiveNow = now != null ? now : clock.instant();

        storageUsageRepository.ensureGroupRowExists(normalizedGroupId);
        StorageUsage usage = storageUsageRepository.findByGroupIdForUpdate(normalizedGroupId)
                .orElseThrow(() -> new IllegalStateException(
                        "Storage quota row missing after initialization for group '" + normalizedGroupId + "'"
                ));

        validateNonNegativeAccounting(usage, normalizedGroupId);
        if (maxStorageBytesOverride != null) {
            usage.setQuotaLimitBytes(Math.max(0L, maxStorageBytesOverride));
        }

        long projectedBytes;
        long nextReserved;
        try {
            long currentReserved = usage.getReservedBytes();
            projectedBytes = Math.addExact(
                    usage.getUsedBytes(),
                    Math.addExact(currentReserved, requestedBytes)
            );
            nextReserved = Math.addExact(currentReserved, requestedBytes);
        } catch (ArithmeticException ex) {
            throw new StorageQuotaExceededException("Group storage quota calculation overflowed");
        }

        if (projectedBytes > usage.getQuotaLimitBytes()) {
            throw new StorageQuotaExceededException(
                    "Upload exceeds remaining storage quota for group '" + normalizedGroupId + "'"
            );
        }

        usage.setReservedBytes(nextReserved);
        usage.setUpdatedAt(effectiveNow);
        storageUsageRepository.save(usage);
    }

    /**
     * Atomically converts a session's reserved bytes into committed {@code usedBytes} and increments
     * {@code assetCount} by 1 while holding the group's pessimistic row lock.
     */
    @Transactional
    public void reconcileCompletedUpload(
            String groupId,
            long reservedToRelease,
            long actualSizeBytes,
            Instant now
    ) {
        reconcileCompletedUpload(groupId, reservedToRelease, actualSizeBytes, null, now);
    }

    @Transactional
    public void reconcileCompletedUpload(
            String groupId,
            long reservedToRelease,
            long actualSizeBytes,
            Long maxStorageBytesOverride,
            Instant now
    ) {
        String normalizedGroupId = validateGroupId(groupId);
        if (reservedToRelease < 0L) {
            throw new IllegalArgumentException("reservedToRelease must not be negative");
        }
        if (actualSizeBytes <= 0L) {
            throw new IllegalArgumentException("actualSizeBytes must be positive");
        }
        Instant effectiveNow = now != null ? now : clock.instant();

        StorageUsage usage = storageUsageRepository.findByGroupIdForUpdate(normalizedGroupId)
                .orElseThrow(() -> new IllegalStateException(
                        "Storage quota record missing for group '" + normalizedGroupId + "'"
                ));

        validateNonNegativeAccounting(usage, normalizedGroupId);
        if (maxStorageBytesOverride != null) {
            usage.setQuotaLimitBytes(Math.max(0L, maxStorageBytesOverride));
        }

        long remainingReserved = usage.getReservedBytes() - reservedToRelease;
        if (remainingReserved < 0L) {
            throw new IllegalStateException("Quota reservation underflow for group '" + normalizedGroupId + "'");
        }

        long newUsed;
        long totalProjected;
        int nextAssetCount;
        try {
            newUsed = Math.addExact(usage.getUsedBytes(), actualSizeBytes);
            totalProjected = Math.addExact(newUsed, remainingReserved);
            nextAssetCount = Math.addExact(usage.getAssetCount(), 1);
        } catch (ArithmeticException ex) {
            throw new StorageQuotaExceededException("Group storage quota calculation overflowed");
        }

        if (totalProjected > usage.getQuotaLimitBytes()) {
            throw new StorageQuotaExceededException(
                    "Completed upload exceeds configured storage quota for group '" + normalizedGroupId + "'"
            );
        }

        usage.setReservedBytes(remainingReserved);
        usage.setUsedBytes(newUsed);
        usage.setAssetCount(nextAssetCount);
        usage.setUpdatedAt(effectiveNow);
        storageUsageRepository.save(usage);
    }

    /**
     * Releases previously reserved bytes (for expired, failed, or abandoned upload sessions)
     * under the group's pessimistic row lock without altering {@code usedBytes} or {@code assetCount}.
     */
    @Transactional
    public void releaseReservation(String groupId, long reservedToRelease, Instant now) {
        String normalizedGroupId = validateGroupId(groupId);
        if (reservedToRelease < 0L) {
            throw new IllegalArgumentException("reservedToRelease must not be negative");
        }
        if (reservedToRelease == 0L) {
            return;
        }
        Instant effectiveNow = now != null ? now : clock.instant();

        StorageUsage usage = storageUsageRepository.findByGroupIdForUpdate(normalizedGroupId)
                .orElseThrow(() -> new IllegalStateException(
                        "Storage quota record missing for group '" + normalizedGroupId + "'"
                ));

        validateNonNegativeAccounting(usage, normalizedGroupId);

        long remainingReserved = usage.getReservedBytes() - reservedToRelease;
        if (remainingReserved < 0L) {
            throw new IllegalStateException("Quota reservation underflow for group '" + normalizedGroupId + "'");
        }

        usage.setReservedBytes(remainingReserved);
        usage.setUpdatedAt(effectiveNow);
        storageUsageRepository.save(usage);
    }

    /**
     * Releases previously committed {@code usedBytes} and decrements {@code assetCount} by 1
     * when a completed upload is later permanently rejected or deleted, without altering {@code reservedBytes}.
     */
    @Transactional
    public void releaseCommittedUsage(String groupId, long bytesToRelease, Instant now) {
        String normalizedGroupId = validateGroupId(groupId);
        if (bytesToRelease <= 0L) {
            throw new IllegalArgumentException("bytesToRelease must be positive");
        }
        Instant effectiveNow = now != null ? now : clock.instant();

        StorageUsage usage = storageUsageRepository.findByGroupIdForUpdate(normalizedGroupId)
                .orElseThrow(() -> new IllegalStateException(
                        "Storage quota record missing for group '" + normalizedGroupId + "'"
                ));

        validateNonNegativeAccounting(usage, normalizedGroupId);

        long remainingUsed = usage.getUsedBytes() - bytesToRelease;
        if (remainingUsed < 0L) {
            throw new IllegalStateException("Committed usage underflow for group '" + normalizedGroupId + "'");
        }
        int remainingAssetCount = usage.getAssetCount() - 1;
        if (remainingAssetCount < 0) {
            throw new IllegalStateException("Asset count underflow for group '" + normalizedGroupId + "'");
        }

        usage.setUsedBytes(remainingUsed);
        usage.setAssetCount(remainingAssetCount);
        usage.setUpdatedAt(effectiveNow);
        storageUsageRepository.save(usage);
    }

    private StorageUsageResponse toResponse(String groupId, StorageUsage usage, Long overrideLimit) {
        long quotaLimit = overrideLimit != null
                ? Math.max(0L, overrideLimit)
                : clampNonNegative(usage.getQuotaLimitBytes());
        long used = clampNonNegative(usage.getUsedBytes());
        long reserved = clampNonNegative(usage.getReservedBytes());
        int assetCount = Math.max(0, usage.getAssetCount() != null ? usage.getAssetCount() : 0);

        long occupied = saturatedAdd(used, reserved);
        long available = Math.max(0L, quotaLimit - occupied);
        double usedPercentage = calculateUsedPercentage(used, quotaLimit);

        return new StorageUsageResponse(
                groupId,
                quotaLimit,
                used,
                reserved,
                available,
                usedPercentage,
                assetCount,
                usage.getUpdatedAt()
        );
    }

    private void validateNonNegativeAccounting(StorageUsage usage, String groupId) {
        if (usage.getQuotaLimitBytes() == null || usage.getQuotaLimitBytes() < 0L
                || usage.getUsedBytes() == null || usage.getUsedBytes() < 0L
                || usage.getReservedBytes() == null || usage.getReservedBytes() < 0L
                || usage.getAssetCount() == null || usage.getAssetCount() < 0) {
            throw new IllegalStateException(
                    "Invalid negative storage accounting detected for group '" + groupId + "'"
            );
        }
    }

    private long clampNonNegative(Long value) {
        return value == null ? 0L : Math.max(0L, value);
    }

    private long saturatedAdd(long a, long b) {
        try {
            return Math.addExact(a, b);
        } catch (ArithmeticException ex) {
            return Long.MAX_VALUE;
        }
    }

    private double calculateUsedPercentage(long usedBytes, long quotaLimitBytes) {
        if (quotaLimitBytes <= 0L || usedBytes <= 0L) {
            return 0.0;
        }
        double percentage = BigDecimal.valueOf(usedBytes)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(quotaLimitBytes), 2, RoundingMode.HALF_UP)
                .doubleValue();
        return Math.min(100.0, Math.max(0.0, percentage));
    }

    private String validateGroupId(String groupId) {
        if (groupId == null || groupId.isBlank()) {
            throw new IllegalArgumentException("groupId must not be blank");
        }
        String trimmed = groupId.trim();
        if (trimmed.length() > MAX_GROUP_ID_LENGTH || !SAFE_GROUP_ID_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("groupId contains invalid characters or exceeds maximum length");
        }
        return trimmed;
    }
}
