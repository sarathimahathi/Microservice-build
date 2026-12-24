package com.circleup.media_service.service;

import com.circleup.media_service.dto.MediaDetailResponse;
import com.circleup.media_service.dto.UpdateMediaMetadataRequest;
import com.circleup.media_service.service.MediaManagementStateService.SoftDeletionResult;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Coordinates authorized media metadata updates and idempotent soft deletion with strictly
 * post-commit MinIO object cleanup so storage failures never roll back database state.
 */
@Service
public class MediaManagementService {

    private static final Logger log = LoggerFactory.getLogger(MediaManagementService.class);

    private final MediaManagementStateService stateService;
    private final MinioStorageService minioStorageService;

    public MediaManagementService(
            MediaManagementStateService stateService,
            MinioStorageService minioStorageService
    ) {
        this.stateService = stateService;
        this.minioStorageService = minioStorageService;
    }

    public MediaDetailResponse updateMetadata(
            UUID mediaId,
            String actorUserId,
            UpdateMediaMetadataRequest request
    ) {
        return stateService.updateMetadata(mediaId, actorUserId, request);
    }

    /**
     * Soft-deletes an asset and its album associations in PostgreSQL, then deletes original
     * and thumbnail objects from MinIO only after the database transaction has committed.
     */
    public void deleteMedia(UUID mediaId, String actorUserId) {
        SoftDeletionResult result = stateService.softDeleteMedia(mediaId, actorUserId);
        if (!result.deletedNow()) {
            return;
        }

        deleteObjectsPostCommitSafely(result);
    }

    private void deleteObjectsPostCommitSafely(SoftDeletionResult result) {
        Set<String> keysToDelete = new LinkedHashSet<>();
        if (result.originalObjectKey() != null && !result.originalObjectKey().isBlank()) {
            keysToDelete.add(result.originalObjectKey());
        }
        for (String thumbnailKey : result.thumbnailObjectKeys()) {
            if (thumbnailKey != null && !thumbnailKey.isBlank()) {
                keysToDelete.add(thumbnailKey);
            }
        }

        int failedCount = 0;
        String lastErrorType = null;
        for (String key : keysToDelete) {
            try {
                minioStorageService.deleteObject(key);
            } catch (RuntimeException ex) {
                failedCount++;
                lastErrorType = ex.getClass().getSimpleName();
            }
        }

        if (failedCount == 0) {
            log.info("Deleted media {} and {} object(s) from storage",
                    result.mediaAssetId(), keysToDelete.size());
            return;
        }

        log.warn("Post-commit MinIO cleanup failed for {} of {} object(s) on deleted media {} (error={}); "
                        + "database soft deletion and quota release remain committed",
                failedCount, keysToDelete.size(), result.mediaAssetId(), lastErrorType);
        try {
            stateService.recordDeletedObjectCleanupFailure(
                    result.mediaAssetId(), failedCount, lastErrorType);
        } catch (RuntimeException auditEx) {
            log.warn("Failed recording deleted object cleanup failure marker for media {} ({})",
                    result.mediaAssetId(), auditEx.getClass().getSimpleName());
        }
    }
}
