package com.circleup.media_service.service;

import com.circleup.media_service.config.OutboxPublisherProperties;
import com.circleup.media_service.repository.OutboxEventRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Micrometer metrics for external lifecycle outbox publishing ({@code MEDIA_READY}, {@code MEDIA_REJECTED}),
 * available both when Kafka publishing is enabled and when disabled.
 */
@Component
public class OutboxMetricsService {

    public static final String METRIC_PUBLISHED = "media.outbox.published";
    public static final String METRIC_FAILED = "media.outbox.failed";
    public static final String METRIC_EXHAUSTED = "media.outbox.exhausted";
    public static final String METRIC_DLQ_FORWARDED = "media.outbox.dlq.forwarded";
    public static final String METRIC_PENDING_GAUGE = "media.outbox.pending.count";
    public static final String METRIC_EXHAUSTED_GAUGE = "media.outbox.exhausted.count";

    private final Counter publishedCounter;
    private final Counter failedCounter;
    private final Counter exhaustedCounter;
    private final Counter dlqForwardedCounter;
    private final OutboxEventRepository outboxEventRepository;
    private final OutboxPublisherProperties properties;

    @Autowired
    public OutboxMetricsService(
            MeterRegistry meterRegistry,
            OutboxEventRepository outboxEventRepository,
            OutboxPublisherProperties properties
    ) {
        MeterRegistry registry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
        this.outboxEventRepository = outboxEventRepository;
        this.properties = properties;
        this.publishedCounter = Counter.builder(METRIC_PUBLISHED)
                .description("Count of external media outbox events published to Kafka")
                .register(registry);
        this.failedCounter = Counter.builder(METRIC_FAILED)
                .description("Count of failed external media outbox publish attempts")
                .register(registry);
        this.exhaustedCounter = Counter.builder(METRIC_EXHAUSTED)
                .description("Count of external media outbox events that exhausted publish retries")
                .register(registry);
        this.dlqForwardedCounter = Counter.builder(METRIC_DLQ_FORWARDED)
                .description("Count of exhausted external media outbox events forwarded to the dead-letter topic")
                .register(registry);

        if (outboxEventRepository != null && properties != null) {
            Gauge.builder(METRIC_PENDING_GAUGE, this, OutboxMetricsService::safelyCountPendingExternalEvents)
                    .description("Current count of unpublished external media outbox events eligible for retry")
                    .register(registry);
            Gauge.builder(METRIC_EXHAUSTED_GAUGE, this, OutboxMetricsService::safelyCountExhaustedExternalEvents)
                    .description("Current count of unpublished external media outbox events with retries exhausted")
                    .register(registry);
        }
    }

    /**
     * Standalone constructor for pure unit tests without a Spring/JPA context.
     */
    public OutboxMetricsService(MeterRegistry meterRegistry) {
        this(meterRegistry, null, null);
    }

    public void incrementPublished() {
        publishedCounter.increment();
    }

    public void incrementFailed() {
        failedCounter.increment();
    }

    public void incrementExhausted() {
        exhaustedCounter.increment();
    }

    public void incrementDlqForwarded() {
        dlqForwardedCounter.increment();
    }

    public long safelyCountPendingExternalEvents() {
        if (outboxEventRepository == null || properties == null) {
            return 0L;
        }
        try {
            return outboxEventRepository.countPendingExternalEvents(
                    OutboxPublishStateService.EXTERNAL_LIFECYCLE_EVENT_TYPES,
                    properties.getMaxRetries()
            );
        } catch (RuntimeException ex) {
            return 0L;
        }
    }

    public long safelyCountExhaustedExternalEvents() {
        if (outboxEventRepository == null || properties == null) {
            return 0L;
        }
        try {
            return outboxEventRepository.countExhaustedExternalEvents(
                    OutboxPublishStateService.EXTERNAL_LIFECYCLE_EVENT_TYPES,
                    properties.getMaxRetries()
            );
        } catch (RuntimeException ex) {
            return 0L;
        }
    }
}
