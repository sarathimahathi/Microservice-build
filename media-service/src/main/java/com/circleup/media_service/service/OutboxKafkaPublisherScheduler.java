package com.circleup.media_service.service;

import com.circleup.media_service.config.OutboxPublisherConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically polls external lifecycle outbox events on its isolated scheduler executor when
 * {@code media.outbox.publisher.enabled=true}.
 */
@Component
@ConditionalOnProperty(name = "media.outbox.publisher.enabled", havingValue = "true")
public class OutboxKafkaPublisherScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxKafkaPublisherScheduler.class);

    private final OutboxKafkaPublisher publisher;

    public OutboxKafkaPublisherScheduler(OutboxKafkaPublisher publisher) {
        this.publisher = publisher;
    }

    @Scheduled(
            fixedDelayString = "${media.outbox.publisher.poll-interval-ms:5000}",
            initialDelayString = "${media.outbox.publisher.initial-delay-ms:10000}",
            scheduler = OutboxPublisherConfig.OUTBOX_KAFKA_TASK_SCHEDULER
    )
    public void pollAndPublish() {
        try {
            publisher.publishPendingBatch();
        } catch (RuntimeException ex) {
            log.error("Outbox Kafka publish poll failed: {}", ex.getClass().getSimpleName());
        }
        try {
            publisher.forwardExhaustedToDlqBatch();
        } catch (RuntimeException ex) {
            log.error("Outbox Kafka DLQ forwarding poll failed: {}", ex.getClass().getSimpleName());
        }
    }
}
