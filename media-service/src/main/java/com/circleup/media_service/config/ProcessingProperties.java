package com.circleup.media_service.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for post-upload media validation, malware scanning, and thumbnail processing.
 */
@Validated
@ConfigurationProperties(prefix = "media.processing")
public class ProcessingProperties {

    private boolean schedulerEnabled = true;

    @Min(value = 500, message = "media.processing.poll-interval-ms must be at least 500 ms")
    private long pollIntervalMs = 5000L;

    @Min(value = 1, message = "media.processing.batch-size must be at least 1")
    @Max(value = 50, message = "media.processing.batch-size must not exceed 50")
    private int batchSize = 5;

    @Min(value = 1, message = "media.processing.max-retries must be at least 1")
    @Max(value = 10, message = "media.processing.max-retries must not exceed 10")
    private int maxRetries = 3;

    @Min(value = 1, message = "media.processing.retry-delay-seconds must be at least 1")
    @Max(value = 3600, message = "media.processing.retry-delay-seconds must not exceed 3600")
    private long retryDelaySeconds = 30L;

    @Min(value = 10, message = "media.processing.claim-lease-seconds must be at least 10")
    @Max(value = 3600, message = "media.processing.claim-lease-seconds must not exceed 3600")
    private long claimLeaseSeconds = 120L;

    public boolean isSchedulerEnabled() {
        return schedulerEnabled;
    }

    public void setSchedulerEnabled(boolean schedulerEnabled) {
        this.schedulerEnabled = schedulerEnabled;
    }

    public long getPollIntervalMs() {
        return pollIntervalMs;
    }

    public void setPollIntervalMs(long pollIntervalMs) {
        this.pollIntervalMs = pollIntervalMs;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public long getRetryDelaySeconds() {
        return retryDelaySeconds;
    }

    public void setRetryDelaySeconds(long retryDelaySeconds) {
        this.retryDelaySeconds = retryDelaySeconds;
    }

    public long getClaimLeaseSeconds() {
        return claimLeaseSeconds;
    }

    public void setClaimLeaseSeconds(long claimLeaseSeconds) {
        this.claimLeaseSeconds = claimLeaseSeconds;
    }
}
