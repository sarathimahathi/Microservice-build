package com.circleup.media_service.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically triggers bounded cleanup of expired and abandoned upload-session quota reservations.
 */
@Component
@ConditionalOnProperty(name = "media.upload.cleanup-enabled", havingValue = "true", matchIfMissing = true)
public class UploadCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(UploadCleanupScheduler.class);

    private final UploadSessionCleanupService cleanupService;

    public UploadCleanupScheduler(UploadSessionCleanupService cleanupService) {
        this.cleanupService = cleanupService;
    }

    @Scheduled(
            fixedDelayString = "${media.upload.cleanup-poll-interval-ms:60000}",
            initialDelayString = "${media.upload.cleanup-initial-delay-ms:15000}"
    )
    public void cleanupExpiredReservations() {
        try {
            cleanupService.cleanupStaleReservations();
        } catch (RuntimeException ex) {
            log.error("Upload reservation cleanup run failed: {}", ex.getClass().getSimpleName());
        }
    }
}
