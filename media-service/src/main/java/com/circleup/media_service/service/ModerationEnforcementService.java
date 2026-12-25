package com.circleup.media_service.service;

import com.circleup.media_service.service.ModerationEnforcementStateService.EnforcementCommitResult;
import java.util.LinkedHashSet;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Coordinates transactional moderation enforcement in PostgreSQL followed strictly by post-commit
 * MinIO cleanup of original and thumbnail objects. Replaces the Step 2 placeholder bean whenever
 * present in the Spring application context.
 */
@Service
public class ModerationEnforcementService implements ModerationEnforcementProcessor {

    private static final Logger log = LoggerFactory.getLogger(ModerationEnforcementService.class);

    private final ModerationEnforcementStateService stateService;
    private final MinioStorageService minioStorageService;

    public ModerationEnforcementService(
            ModerationEnforcementStateService stateService,
            MinioStorageService minioStorageService
    ) {
        this.stateService = stateService;
        this.minioStorageService = minioStorageService;
    }

    @Override
    public void process(AdminEnforcementEvent event) {
        if (event == null) {
            throw new IllegalArgumentException("AdminEnforcementEvent must not be null");
        }

        EnforcementCommitResult result;
        try {
            result = stateService.enforceRemoval(event);
        } catch (DataIntegrityViolationException ex) {
            if (stateService.isAlreadyProcessed(event.eventId(), event.moderationActionId())) {
                log.info("Detected concurrent duplicate moderation event {} actionId={}; skipping cleanly",
                        event.eventId(), event.moderationActionId());
                return;
            }
            throw ex;
        }

        if (!result.cleanupRequired()) {
            return;
        }

        deleteObjectsPostCommitSafely(event, result);
    }

    private void deleteObjectsPostCommitSafely(AdminEnforcementEvent event, EnforcementCommitResult result) {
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
            log.info("Enforced moderation removal on media {} and deleted {} object(s) from storage",
                    result.mediaAssetId(), keysToDelete.size());
            return;
        }

        log.warn("Post-commit MinIO cleanup failed for {} of {} object(s) on moderated media {} (error={}); "
                        + "DB takedown, quota release, and processed receipt remain committed",
                failedCount, keysToDelete.size(), result.mediaAssetId(), lastErrorType);
        try {
            stateService.recordCleanupFailure(event, result.mediaAssetId(), failedCount, lastErrorType);
        } catch (RuntimeException auditEx) {
            log.warn("Failed recording moderated object cleanup failure audit for media {} ({})",
                    result.mediaAssetId(), auditEx.getClass().getSimpleName());
        }
    }
}
