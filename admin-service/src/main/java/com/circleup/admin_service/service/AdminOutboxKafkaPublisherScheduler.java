package com.circleup.admin_service.service;

import com.circleup.admin_service.config.AdminOutboxPublisherConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically polls pending enforcement outbox events on a dedicated single-thread executor
 * when {@code circleup.outbox.publisher.enabled=true}.
 */
@Component
@ConditionalOnProperty(name = "circleup.outbox.publisher.enabled", havingValue = "true")
public class AdminOutboxKafkaPublisherScheduler {

    private static final Logger log = LoggerFactory.getLogger(AdminOutboxKafkaPublisherScheduler.class);

    private final AdminOutboxKafkaPublisher publisher;

    public AdminOutboxKafkaPublisherScheduler(AdminOutboxKafkaPublisher publisher) {
        this.publisher = publisher;
    }

    @Scheduled(
            fixedDelayString = "${circleup.outbox.publisher.poll-interval-ms:5000}",
            initialDelayString = "${circleup.outbox.publisher.initial-delay-ms:10000}",
            scheduler = AdminOutboxPublisherConfig.OUTBOX_KAFKA_TASK_SCHEDULER
    )
    public void pollAndPublish() {
        try {
            publisher.publishPendingBatch();
        } catch (RuntimeException ex) {
            log.error("Admin outbox Kafka publish poll failed: {}", ex.getClass().getSimpleName());
        }
    }
}
