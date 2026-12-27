package com.circleup.media_service.config;

import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.service.OutboxPublishStateService;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Spring Boot Actuator health indicator exposing safe operational counts for pending
 * and exhausted external lifecycle outbox events without exposing payloads or secrets.
 */
@Component("outbox")
public class OutboxHealthIndicator implements HealthIndicator {

    private final OutboxEventRepository outboxEventRepository;
    private final OutboxPublisherProperties properties;

    public OutboxHealthIndicator(
            OutboxEventRepository outboxEventRepository,
            OutboxPublisherProperties properties
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.properties = properties;
    }

    @Override
    public Health health() {
        try {
            long pending = outboxEventRepository.countPendingExternalEvents(
                    OutboxPublishStateService.EXTERNAL_LIFECYCLE_EVENT_TYPES,
                    properties.getMaxRetries()
            );
            long exhausted = outboxEventRepository.countExhaustedExternalEvents(
                    OutboxPublishStateService.EXTERNAL_LIFECYCLE_EVENT_TYPES,
                    properties.getMaxRetries()
            );
            return Health.up()
                    .withDetail("publisherEnabled", properties.isEnabled())
                    .withDetail("dlqEnabled", properties.isDlqEnabled())
                    .withDetail("pendingExternalEvents", pending)
                    .withDetail("exhaustedExternalEvents", exhausted)
                    .build();
        } catch (Exception ex) {
            return Health.down()
                    .withDetail("reason", "Unable to inspect outbox backlog (" + ex.getClass().getSimpleName() + ")")
                    .build();
        }
    }
}
