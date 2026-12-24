package com.circleup.media_service.service;

import com.circleup.media_service.config.UploadProperties;
import com.circleup.media_service.entity.UploadSessionStatus;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.service.UploadSessionCleanupStateService.CleanupOutcome;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * Coordinates bounded batch cleanup of expired and permanently failed/cancelled upload sessions
 * so trapped storage reservations are released safely and idempotently.
 */
@Service
public class UploadSessionCleanupService {

    private static final Logger log = LoggerFactory.getLogger(UploadSessionCleanupService.class);
    private static final List<UploadSessionStatus> ACTIVE_STATUSES =
            List.of(UploadSessionStatus.INITIATED, UploadSessionStatus.UPLOADING);
    private static final List<UploadSessionStatus> TERMINAL_CLEANUP_STATUSES =
            List.of(UploadSessionStatus.FAILED, UploadSessionStatus.CANCELLED, UploadSessionStatus.EXPIRED);

    private final UploadSessionRepository uploadSessionRepository;
    private final UploadSessionCleanupStateService cleanupStateService;
    private final UploadProperties uploadProperties;
    private final Clock clock;

    public UploadSessionCleanupService(
            UploadSessionRepository uploadSessionRepository,
            UploadSessionCleanupStateService cleanupStateService,
            UploadProperties uploadProperties,
            Clock clock
    ) {
        this.uploadSessionRepository = uploadSessionRepository;
        this.cleanupStateService = cleanupStateService;
        this.uploadProperties = uploadProperties;
        this.clock = clock;
    }

    /**
     * Finds up to {@code media.upload.cleanup-batch-size} expired or failed upload sessions
     * and releases each eligible reservation in an isolated short transaction.
     */
    public CleanupBatchSummary cleanupStaleReservations() {
        return cleanupStaleReservations(uploadProperties.getCleanupBatchSize());
    }

    /**
     * Executes one bounded cleanup sweep using the supplied batch limit.
     */
    public CleanupBatchSummary cleanupStaleReservations(int batchSize) {
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be at least 1");
        }

        Instant now = clock.instant();
        List<UUID> candidateIds = uploadSessionRepository.findCleanupCandidateIds(
                ACTIVE_STATUSES,
                TERMINAL_CLEANUP_STATUSES,
                now,
                PageRequest.of(0, batchSize)
        );

        int releasedCount = 0;
        long releasedBytes = 0L;
        for (UUID sessionId : candidateIds) {
            try {
                CleanupOutcome outcome = cleanupStateService.releaseIfEligible(sessionId, now);
                if (outcome.released()) {
                    releasedCount++;
                    releasedBytes += outcome.releasedBytes();
                }
            } catch (RuntimeException ex) {
                log.warn("Failed releasing upload reservation for session {}: {}",
                        sessionId, ex.getClass().getSimpleName());
            }
        }

        if (releasedCount > 0) {
            log.info("Released {} stale upload reservations totaling {} bytes (scanned={})",
                    releasedCount, releasedBytes, candidateIds.size());
        }

        return new CleanupBatchSummary(candidateIds.size(), releasedCount, releasedBytes);
    }

    public record CleanupBatchSummary(int scannedCount, int releasedCount, long releasedBytes) {
    }
}
