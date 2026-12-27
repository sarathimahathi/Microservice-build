package com.circleup.media_service.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for the disabled-by-default Admin moderation enforcement Kafka consumer.
 * Broker addresses and the shared enforcement topic must be configured explicitly before setting
 * {@code media.moderation.consumer.enabled=true}.
 */
@Validated
@ConfigurationProperties(prefix = "media.moderation.consumer")
public class ModerationConsumerProperties {

    private boolean enabled = false;

    private String topic = "";

    private String groupId = "media-service-moderation-enforcement";

    @Min(value = 1, message = "media.moderation.consumer.concurrency must be at least 1")
    @Max(value = 10, message = "media.moderation.consumer.concurrency must not exceed 10")
    private int concurrency = 1;

    @Min(value = 0, message = "media.moderation.consumer.max-retry-attempts must be zero or positive")
    @Max(value = 10, message = "media.moderation.consumer.max-retry-attempts must not exceed 10")
    private long maxRetryAttempts = 3L;

    @Min(value = 100, message = "media.moderation.consumer.retry-backoff-ms must be at least 100 ms")
    @Max(value = 60000, message = "media.moderation.consumer.retry-backoff-ms must not exceed 60000 ms")
    private long retryBackoffMs = 2000L;

    private boolean dlqEnabled = false;

    private String dlqTopic = "";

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

    public String getGroupId() {
        return groupId;
    }

    public void setGroupId(String groupId) {
        this.groupId = groupId;
    }

    public int getConcurrency() {
        return concurrency;
    }

    public void setConcurrency(int concurrency) {
        this.concurrency = concurrency;
    }

    public long getMaxRetryAttempts() {
        return maxRetryAttempts;
    }

    public void setMaxRetryAttempts(long maxRetryAttempts) {
        this.maxRetryAttempts = maxRetryAttempts;
    }

    public long getRetryBackoffMs() {
        return retryBackoffMs;
    }

    public void setRetryBackoffMs(long retryBackoffMs) {
        this.retryBackoffMs = retryBackoffMs;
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
