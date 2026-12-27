package com.circleup.media_service.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically polls the transactional outbox via {@link MediaProcessingWorker}
 * to process completed media uploads asynchronously.
 */
@Component
@ConditionalOnProperty(name = "media.processing.scheduler-enabled", havingValue = "true", matchIfMissing = true)
public class MediaProcessingScheduler {

    private static final Logger log = LoggerFactory.getLogger(MediaProcessingScheduler.class);

    private final MediaProcessingWorker worker;

    public MediaProcessingScheduler(MediaProcessingWorker worker) {
        this.worker = worker;
    }

    @Scheduled(
            fixedDelayString = "${media.processing.poll-interval-ms:5000}",
            initialDelayString = "${media.processing.initial-delay-ms:5000}"
    )
    public void pollAndProcess() {
        try {
            worker.processPendingBatch();
        } catch (RuntimeException ex) {
            log.error("Post-upload processing poll failed: {}", ex.getClass().getSimpleName());
        }
    }
}
