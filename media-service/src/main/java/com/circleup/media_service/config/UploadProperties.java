package com.circleup.media_service.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties governing upload intent sessions and short-lived upload expirations.
 */
@Validated
@ConfigurationProperties(prefix = "media.upload")
public class UploadProperties {

    @Min(value = 30, message = "media.upload.session-expiry-seconds must be at least 30 seconds")
    @Max(value = 3600, message = "media.upload.session-expiry-seconds must not exceed 3600 seconds")
    private int sessionExpirySeconds = 300;

    private boolean cleanupEnabled = true;

    @Min(value = 500, message = "media.upload.cleanup-poll-interval-ms must be at least 500 ms")
    private long cleanupPollIntervalMs = 60_000L;

    @Min(value = 0, message = "media.upload.cleanup-initial-delay-ms must be zero or positive")
    private long cleanupInitialDelayMs = 15_000L;

    @Min(value = 1, message = "media.upload.cleanup-batch-size must be at least 1")
    @Max(value = 500, message = "media.upload.cleanup-batch-size must not exceed 500")
    private int cleanupBatchSize = 50;

    public int getSessionExpirySeconds() {
        return sessionExpirySeconds;
    }

    public void setSessionExpirySeconds(int sessionExpirySeconds) {
        this.sessionExpirySeconds = sessionExpirySeconds;
    }

    public boolean isCleanupEnabled() {
        return cleanupEnabled;
    }

    public void setCleanupEnabled(boolean cleanupEnabled) {
        this.cleanupEnabled = cleanupEnabled;
    }

    public long getCleanupPollIntervalMs() {
        return cleanupPollIntervalMs;
    }

    public void setCleanupPollIntervalMs(long cleanupPollIntervalMs) {
        this.cleanupPollIntervalMs = cleanupPollIntervalMs;
    }

    public long getCleanupInitialDelayMs() {
        return cleanupInitialDelayMs;
    }

    public void setCleanupInitialDelayMs(long cleanupInitialDelayMs) {
        this.cleanupInitialDelayMs = cleanupInitialDelayMs;
    }

    public int getCleanupBatchSize() {
        return cleanupBatchSize;
    }

    public void setCleanupBatchSize(int cleanupBatchSize) {
        this.cleanupBatchSize = cleanupBatchSize;
    }
}
