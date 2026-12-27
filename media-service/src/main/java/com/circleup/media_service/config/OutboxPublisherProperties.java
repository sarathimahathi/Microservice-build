package com.circleup.media_service.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties governing the disabled-by-default transactional outbox Kafka publisher.
 * Production broker addresses and topic names must be supplied explicitly via configuration/env vars
 * before setting {@code media.outbox.publisher.enabled=true}.
 */
@Validated
@ConfigurationProperties(prefix = "media.outbox.publisher")
public class OutboxPublisherProperties {

    static final long MINIMUM_LEASE_HEADROOM_MS = 10_000L;

    private boolean enabled = false;

    private String topic = "";

    @Min(value = 1, message = "media.outbox.publisher.batch-size must be at least 1")
    @Max(value = 100, message = "media.outbox.publisher.batch-size must not exceed 100")
    private int batchSize = 10;

    @Min(value = 500, message = "media.outbox.publisher.poll-interval-ms must be at least 500 ms")
    private long pollIntervalMs = 5000L;

    @Min(value = 0, message = "media.outbox.publisher.initial-delay-ms must be zero or positive")
    private long initialDelayMs = 10_000L;

    @Min(value = 15, message = "media.outbox.publisher.claim-lease-seconds must be at least 15 seconds")
    @Max(value = 3600, message = "media.outbox.publisher.claim-lease-seconds must not exceed 3600 seconds")
    private long claimLeaseSeconds = 120L;

    @Min(value = 500, message = "media.outbox.publisher.send-timeout-ms must be at least 500 ms")
    @Max(value = 60000, message = "media.outbox.publisher.send-timeout-ms must not exceed 60000 ms")
    private long sendTimeoutMs = 5000L;

    @Min(value = 0, message = "media.outbox.publisher.max-retries must be zero or positive")
    @Max(value = 20, message = "media.outbox.publisher.max-retries must not exceed 20")
    private int maxRetries = 5;

    @Min(value = 100, message = "media.outbox.publisher.initial-backoff-ms must be at least 100 ms")
    @Max(value = 60000, message = "media.outbox.publisher.initial-backoff-ms must not exceed 60000 ms")
    private long initialBackoffMs = 2000L;

    @Min(value = 1000, message = "media.outbox.publisher.max-backoff-ms must be at least 1000 ms")
    @Max(value = 3600000, message = "media.outbox.publisher.max-backoff-ms must not exceed 3600000 ms")
    private long maxBackoffMs = 300_000L;

    private boolean dlqEnabled = false;

    private String dlqTopic = "";

    @AssertTrue(
            message = "media.outbox.publisher.claim-lease-seconds must exceed "
                    + "(batch-size * send-timeout-ms) + 10000 ms safety headroom"
    )
    public boolean isLeaseDurationSafeForBatch() {
        long claimLeaseMs = Math.multiplyExact(claimLeaseSeconds, 1000L);
        long maxBatchBudgetMs = Math.multiplyExact((long) batchSize, sendTimeoutMs) + MINIMUM_LEASE_HEADROOM_MS;
        return claimLeaseMs >= maxBatchBudgetMs;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getTopic() {
        return topic;
    }

    public void setTopic(String topic) {
        this.topic = topic;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public long getPollIntervalMs() {
        return pollIntervalMs;
    }

    public void setPollIntervalMs(long pollIntervalMs) {
        this.pollIntervalMs = pollIntervalMs;
    }

    public long getInitialDelayMs() {
        return initialDelayMs;
    }

    public void setInitialDelayMs(long initialDelayMs) {
        this.initialDelayMs = initialDelayMs;
    }

    public long getClaimLeaseSeconds() {
        return claimLeaseSeconds;
    }

    public void setClaimLeaseSeconds(long claimLeaseSeconds) {
        this.claimLeaseSeconds = claimLeaseSeconds;
    }

    public long getSendTimeoutMs() {
        return sendTimeoutMs;
    }

    public void setSendTimeoutMs(long sendTimeoutMs) {
        this.sendTimeoutMs = sendTimeoutMs;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public long getInitialBackoffMs() {
        return initialBackoffMs;
    }

    public void setInitialBackoffMs(long initialBackoffMs) {
        this.initialBackoffMs = initialBackoffMs;
    }

    public long getMaxBackoffMs() {
        return maxBackoffMs;
    }

    public void setMaxBackoffMs(long maxBackoffMs) {
        this.maxBackoffMs = maxBackoffMs;
    }

    public boolean isDlqEnabled() {
        return dlqEnabled;
    }

    public void setDlqEnabled(boolean dlqEnabled) {
        this.dlqEnabled = dlqEnabled;
    }

    public String getDlqTopic() {
        return dlqTopic;
    }

    public void setDlqTopic(String dlqTopic) {
        this.dlqTopic = dlqTopic;
    }
}
