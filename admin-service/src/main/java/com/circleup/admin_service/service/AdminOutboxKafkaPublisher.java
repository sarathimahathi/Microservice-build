package com.circleup.admin_service.service;

import com.circleup.admin_service.config.AdminOutboxPublisherProperties;
import com.circleup.admin_service.service.AdminOutboxKafkaMessageMapper.OutboxKafkaMessage;
import com.circleup.admin_service.service.AdminOutboxKafkaMessageMapper.OutboxSerializationException;
import com.circleup.admin_service.service.AdminOutboxPublishStateService.ClaimedOutboxEvent;
import com.circleup.admin_service.service.AdminOutboxPublishStateService.MarkPublishedOutcome;
import com.circleup.admin_service.service.AdminOutboxPublishStateService.PublishFailureOutcome;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;

/**
 * Publishes claimed {@code ADMIN_ENFORCEMENT_REQUESTED} outbox events to Kafka with bounded
 * broker acknowledgement waits and at-least-once delivery semantics, keeping Kafka I/O
 * strictly outside database transactions.
 */
@Service
@ConditionalOnProperty(name = "circleup.outbox.publisher.enabled", havingValue = "true")
public class AdminOutboxKafkaPublisher {

    private static final Logger log = LoggerFactory.getLogger(AdminOutboxKafkaPublisher.class);
    private static final long LEASE_SAFETY_MARGIN_MS = 2000L;

    private final AdminOutboxPublishStateService stateService;
    private final AdminOutboxKafkaMessageMapper messageMapper;
    private final KafkaTemplate<Object, Object> kafkaTemplate;
    private final AdminOutboxPublisherProperties properties;

    public AdminOutboxKafkaPublisher(
            AdminOutboxPublishStateService stateService,
            AdminOutboxKafkaMessageMapper messageMapper,
            KafkaTemplate<Object, Object> kafkaTemplate,
            AdminOutboxPublisherProperties properties
    ) {
        this.stateService = stateService;
        this.messageMapper = messageMapper;
        this.kafkaTemplate = kafkaTemplate;
        this.properties = properties;
    }

    /**
     * Claims and publishes one bounded batch of pending enforcement outbox events.
     */
    public int publishPendingBatch() {
        long batchStartNanos = System.nanoTime();
        List<ClaimedOutboxEvent> claimed = stateService.claimPublishBatch();
        if (claimed.isEmpty()) {
            return 0;
        }

        long leaseNanos = TimeUnit.SECONDS.toNanos(properties.getClaimLeaseSeconds());
        long reserveNanos = TimeUnit.MILLISECONDS.toNanos(properties.getSendTimeoutMs() + LEASE_SAFETY_MARGIN_MS);
        long batchDeadlineNanos = batchStartNanos + Math.max(0L, leaseNanos - reserveNanos);

        int attempted = 0;
        for (int i = 0; i < claimed.size(); i++) {
            if (i > 0 && System.nanoTime() >= batchDeadlineNanos) {
                log.warn("Stopping admin outbox batch early after {} events with {} remaining to preserve lease headroom",
                        attempted, claimed.size() - i);
                releaseUnattemptedClaims(claimed.subList(i, claimed.size()));
                break;
            }

            attempted++;
            StepOutcome outcome = publishSingleEvent(claimed.get(i));
            if (outcome == StepOutcome.ABORT_AND_RELEASE_REMAINING) {
                if (i + 1 < claimed.size()) {
                    releaseUnattemptedClaims(claimed.subList(i + 1, claimed.size()));
                }
                break;
            }
        }
        return attempted;
    }

    private StepOutcome publishSingleEvent(ClaimedOutboxEvent event) {
        OutboxKafkaMessage message;
        try {
            message = messageMapper.toKafkaMessage(event);
        } catch (OutboxSerializationException ex) {
            log.warn("Admin outbox event {} ({}) failed serialization: {}",
                    event.eventId(), event.eventType(), ex.getMessage());
            safelyRecordFailure(event, ex.getMessage());
            return StepOutcome.CONTINUE_NEXT;
        }

        try {
            long sendStartNanos = System.nanoTime();
            CompletableFuture<SendResult<Object, Object>> future = kafkaTemplate.send(
                    properties.getTopic(),
                    message.messageKey(),
                    message.valueJson()
            );
            if (future == null) {
                throw new IllegalStateException("KafkaTemplate.send returned null future");
            }
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - sendStartNanos);
            long remainingWaitMs = Math.max(1L, properties.getSendTimeoutMs() - elapsedMs);
            future.get(remainingWaitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while awaiting Kafka ack for admin outbox event {}", event.eventId());
            safelyRecordFailure(event, "Kafka publish interrupted");
            return StepOutcome.ABORT_AND_RELEASE_REMAINING;
        } catch (TimeoutException ex) {
            log.warn("Timed out awaiting Kafka ack for admin outbox event {} after {} ms",
                    event.eventId(), properties.getSendTimeoutMs());
            safelyRecordFailure(event, "Kafka broker acknowledgement timed out");
            return StepOutcome.ABORT_AND_RELEASE_REMAINING;
        } catch (ExecutionException ex) {
            String causeType = ex.getCause() != null
                    ? ex.getCause().getClass().getSimpleName()
                    : ex.getClass().getSimpleName();
            log.warn("Kafka broker rejected admin outbox event {}: {}", event.eventId(), causeType);
            safelyRecordFailure(event, "Kafka publish failed (" + causeType + ")");
            return StepOutcome.ABORT_AND_RELEASE_REMAINING;
        } catch (RuntimeException ex) {
            log.warn("Kafka send error for admin outbox event {}: {}", event.eventId(), ex.getClass().getSimpleName());
            safelyRecordFailure(event, "Kafka publish error (" + ex.getClass().getSimpleName() + ")");
            return StepOutcome.ABORT_AND_RELEASE_REMAINING;
        }

        try {
            MarkPublishedOutcome outcome = stateService.markPublished(event.eventId(), event.claimToken());
            if (outcome == MarkPublishedOutcome.STALE_OR_NOT_FOUND) {
                log.warn("Ignored stale claim marking admin outbox event {} published; duplicate delivery may occur",
                        event.eventId());
            }
        } catch (RuntimeException ex) {
            log.error("Kafka acknowledged admin outbox event {} but marking published in DB failed ({})",
                    event.eventId(), ex.getClass().getSimpleName());
        }
        return StepOutcome.CONTINUE_NEXT;
    }

    private void safelyRecordFailure(ClaimedOutboxEvent event, String safeError) {
        try {
            PublishFailureOutcome outcome = stateService.markPublishFailed(
                    event.eventId(), event.claimToken(), safeError);
            if (outcome == PublishFailureOutcome.RETRIES_EXHAUSTED) {
                log.error("Admin outbox event {} ({}) exhausted publish retries and remains unpublished",
                        event.eventId(), event.eventType());
            }
        } catch (RuntimeException ex) {
            log.warn("Failed recording publish failure for admin outbox event {} ({})",
                    event.eventId(), ex.getClass().getSimpleName());
        }
    }

    private void releaseUnattemptedClaims(List<ClaimedOutboxEvent> unattempted) {
        for (ClaimedOutboxEvent event : unattempted) {
            try {
                stateService.releaseClaim(event.eventId(), event.claimToken());
            } catch (RuntimeException ex) {
                log.warn("Failed releasing unattempted claim for admin outbox event {} ({})",
                        event.eventId(), ex.getClass().getSimpleName());
            }
        }
    }

    private enum StepOutcome {
        CONTINUE_NEXT,
        ABORT_AND_RELEASE_REMAINING
    }
}
