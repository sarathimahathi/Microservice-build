package com.circleup.media_service.service;

import com.circleup.media_service.config.OutboxPublisherProperties;
import com.circleup.media_service.service.OutboxKafkaMessageMapper.OutboxKafkaMessage;
import com.circleup.media_service.service.OutboxKafkaMessageMapper.OutboxSerializationException;
import com.circleup.media_service.service.OutboxPublishStateService.ClaimedDlqEvent;
import com.circleup.media_service.service.OutboxPublishStateService.ClaimedOutboxEvent;
import com.circleup.media_service.service.OutboxPublishStateService.MarkDlqForwardedOutcome;
import com.circleup.media_service.service.OutboxPublishStateService.MarkPublishedOutcome;
import com.circleup.media_service.service.OutboxPublishStateService.PublishFailureOutcome;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;

/**
 * Publishes claimed external lifecycle outbox events ({@code MEDIA_READY}, {@code MEDIA_REJECTED})
 * to Kafka with bounded acknowledgement waits and at-least-once delivery semantics.
 *
 * <p>Database transactions are kept strictly separate from Kafka broker network I/O.
 * Downstream consumers must enforce idempotency via {@code eventId}.
 */
@Service
@ConditionalOnProperty(name = "media.outbox.publisher.enabled", havingValue = "true")
public class OutboxKafkaPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxKafkaPublisher.class);
    private static final long LEASE_SAFETY_MARGIN_MS = 2000L;

    private final OutboxPublishStateService stateService;
    private final OutboxKafkaMessageMapper messageMapper;
    private final KafkaTemplate<Object, Object> kafkaTemplate;
    private final OutboxPublisherProperties properties;
    private final OutboxMetricsService metricsService;

    @Autowired
    public OutboxKafkaPublisher(
            OutboxPublishStateService stateService,
            OutboxKafkaMessageMapper messageMapper,
            KafkaTemplate<Object, Object> kafkaTemplate,
            OutboxPublisherProperties properties,
            OutboxMetricsService metricsService
    ) {
        this.stateService = stateService;
        this.messageMapper = messageMapper;
        this.kafkaTemplate = kafkaTemplate;
        this.properties = properties;
        this.metricsService = metricsService != null
                ? metricsService
                : new OutboxMetricsService(new SimpleMeterRegistry());
    }

    public OutboxKafkaPublisher(
            OutboxPublishStateService stateService,
            OutboxKafkaMessageMapper messageMapper,
            KafkaTemplate<Object, Object> kafkaTemplate,
            OutboxPublisherProperties properties
    ) {
        this(stateService, messageMapper, kafkaTemplate, properties,
                new OutboxMetricsService(new SimpleMeterRegistry()));
    }

    /**
     * Claims and attempts to publish one bounded batch of external lifecycle outbox events.
     * Enforces remaining claim-lease budget and aborts remaining broker calls immediately on
     * broker transport failure, cleanly releasing un-attempted claims for the next poll.
     *
     * @return number of events attempted in this batch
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
                int remaining = claimed.size() - i;
                log.warn("Stopping outbox batch early after {} events with {} remaining to preserve claim lease safety margin",
                        attempted, remaining);
                safelyReleaseUnattemptedClaims(claimed.subList(i, claimed.size()));
                break;
            }

            attempted++;
            StepOutcome outcome = publishSingleEvent(claimed.get(i));
            if (outcome == StepOutcome.ABORT_AND_RELEASE_REMAINING) {
                if (i + 1 < claimed.size()) {
                    safelyReleaseUnattemptedClaims(claimed.subList(i + 1, claimed.size()));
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
            log.warn("Outbox event {} ({}) failed serialization: {}",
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
            long sendElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - sendStartNanos);
            long remainingWaitMs = Math.max(1L, properties.getSendTimeoutMs() - sendElapsedMs);
            future.get(remainingWaitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while awaiting Kafka acknowledgement for outbox event {}", event.eventId());
            safelyRecordFailure(event, "Kafka publish interrupted");
            return StepOutcome.ABORT_AND_RELEASE_REMAINING;
        } catch (TimeoutException ex) {
            log.warn("Timed out awaiting Kafka acknowledgement for outbox event {} after {} ms",
                    event.eventId(), properties.getSendTimeoutMs());
            safelyRecordFailure(event, "Kafka broker acknowledgement timed out");
            return StepOutcome.ABORT_AND_RELEASE_REMAINING;
        } catch (ExecutionException ex) {
            String causeType = ex.getCause() != null
                    ? ex.getCause().getClass().getSimpleName()
                    : ex.getClass().getSimpleName();
            log.warn("Kafka broker rejected or failed outbox event {}: {}", event.eventId(), causeType);
            safelyRecordFailure(event, "Kafka publish failed (" + causeType + ")");
            return StepOutcome.ABORT_AND_RELEASE_REMAINING;
        } catch (RuntimeException ex) {
            String errorType = ex.getClass().getSimpleName();
            log.warn("Kafka send error for outbox event {}: {}", event.eventId(), errorType);
            safelyRecordFailure(event, "Kafka publish error (" + errorType + ")");
            return StepOutcome.ABORT_AND_RELEASE_REMAINING;
        }

        try {
            MarkPublishedOutcome outcome = stateService.markPublished(event.eventId(), event.claimToken());
            if (outcome == MarkPublishedOutcome.PUBLISHED) {
                metricsService.incrementPublished();
            } else if (outcome == MarkPublishedOutcome.STALE_OR_NOT_FOUND) {
                log.warn("Ignored stale claim when marking outbox event {} published; duplicate delivery may occur",
                        event.eventId());
            }
        } catch (RuntimeException ex) {
            log.error("Kafka acknowledged outbox event {} but marking published in DB failed ({}); "
                    + "at-least-once duplicate delivery may occur",
                    event.eventId(), ex.getClass().getSimpleName());
        }
        return StepOutcome.CONTINUE_NEXT;
    }

    /**
     * When {@code media.outbox.publisher.dlq-enabled=true}, forwards claimed exhausted events
     * idempotently to the configured dead-letter topic without discarding the original DB row.
     */
    public int forwardExhaustedToDlqBatch() {
        if (!properties.isDlqEnabled()) {
            return 0;
        }
        long batchStartNanos = System.nanoTime();
        List<ClaimedDlqEvent> claimed = stateService.claimDlqBatch();
        if (claimed.isEmpty()) {
            return 0;
        }

        long leaseNanos = TimeUnit.SECONDS.toNanos(properties.getClaimLeaseSeconds());
        long reserveNanos = TimeUnit.MILLISECONDS.toNanos(properties.getSendTimeoutMs() + LEASE_SAFETY_MARGIN_MS);
        long batchDeadlineNanos = batchStartNanos + Math.max(0L, leaseNanos - reserveNanos);

        int attempted = 0;
        for (int i = 0; i < claimed.size(); i++) {
            if (i > 0 && System.nanoTime() >= batchDeadlineNanos) {
                releaseRemainingDlqClaims(claimed.subList(i, claimed.size()));
                break;
            }
            attempted++;
            if (forwardSingleDlqEvent(claimed.get(i)) == StepOutcome.ABORT_AND_RELEASE_REMAINING) {
                if (i + 1 < claimed.size()) {
                    releaseRemainingDlqClaims(claimed.subList(i + 1, claimed.size()));
                }
                break;
            }
        }
        return attempted;
    }

    private StepOutcome forwardSingleDlqEvent(ClaimedDlqEvent dlqEvent) {
        ClaimedOutboxEvent event = dlqEvent.event();
        OutboxKafkaMessage message = messageMapper.toDlqMessage(
                event,
                dlqEvent.retryCount(),
                dlqEvent.lastError(),
                Instant.now()
        );
        try {
            long sendStartNanos = System.nanoTime();
            CompletableFuture<SendResult<Object, Object>> future = kafkaTemplate.send(
                    properties.getDlqTopic(),
                    message.messageKey(),
                    message.valueJson()
            );
            if (future == null) {
                throw new IllegalStateException("KafkaTemplate.send returned null future");
            }
            long sendElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - sendStartNanos);
            long remainingWaitMs = Math.max(1L, properties.getSendTimeoutMs() - sendElapsedMs);
            future.get(remainingWaitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while forwarding exhausted outbox event {} to DLQ", event.eventId());
            releaseRemainingDlqClaims(List.of(dlqEvent));
            return StepOutcome.ABORT_AND_RELEASE_REMAINING;
        } catch (TimeoutException | ExecutionException | RuntimeException ex) {
            log.warn("Failed forwarding exhausted outbox event {} to DLQ ({})",
                    event.eventId(), ex.getClass().getSimpleName());
            releaseRemainingDlqClaims(List.of(dlqEvent));
            return StepOutcome.ABORT_AND_RELEASE_REMAINING;
        }

        try {
            MarkDlqForwardedOutcome outcome = stateService.markDlqForwarded(event.eventId(), event.claimToken());
            if (outcome == MarkDlqForwardedOutcome.FORWARDED) {
                metricsService.incrementDlqForwarded();
            }
        } catch (RuntimeException ex) {
            log.warn("DLQ send succeeded for event {} but audit persistence failed ({})",
                    event.eventId(), ex.getClass().getSimpleName());
        }
        return StepOutcome.CONTINUE_NEXT;
    }

    private void releaseRemainingDlqClaims(List<ClaimedDlqEvent> remaining) {
        List<ClaimedOutboxEvent> unattempted = remaining.stream()
                .map(ClaimedDlqEvent::event)
                .toList();
        safelyReleaseUnattemptedClaims(unattempted);
    }

    private void safelyReleaseUnattemptedClaims(List<ClaimedOutboxEvent> unattempted) {
        try {
            stateService.releaseUnattemptedClaims(unattempted);
        } catch (RuntimeException ex) {
            log.warn("Failed releasing {} un-attempted outbox claims ({}); claims will expire via lease",
                    unattempted.size(), ex.getClass().getSimpleName());
        }
    }

    private enum StepOutcome {
        CONTINUE_NEXT,
        ABORT_AND_RELEASE_REMAINING
    }

    private void safelyRecordFailure(ClaimedOutboxEvent event, String safeError) {
        try {
            PublishFailureOutcome outcome = stateService.markPublishFailed(
                    event.eventId(), event.claimToken(), safeError);
            if (outcome == PublishFailureOutcome.RETRY_SCHEDULED) {
                metricsService.incrementFailed();
            } else if (outcome == PublishFailureOutcome.RETRIES_EXHAUSTED) {
                metricsService.incrementFailed();
                metricsService.incrementExhausted();
                log.error("Outbox event {} ({}) exhausted publish retries and remains unpublished for inspection",
                        event.eventId(), event.eventType());
            }
        } catch (RuntimeException ex) {
            log.warn("Failed recording retry state for outbox event {} ({})",
                    event.eventId(), ex.getClass().getSimpleName());
        }
    }
}
