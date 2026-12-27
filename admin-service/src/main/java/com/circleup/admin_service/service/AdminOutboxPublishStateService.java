package com.circleup.admin_service.service;

import com.circleup.admin_service.config.AdminOutboxPublisherProperties;
import com.circleup.admin_service.entity.OutboxEvent;
import com.circleup.admin_service.integration.OutboxEnforcementDispatchAdapter;
import com.circleup.admin_service.repository.OutboxEventRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages short PostgreSQL transactions for claiming Admin Service enforcement outbox events via
 * {@code FOR UPDATE SKIP LOCKED}, validating claim tokens before marking events published,
 * and scheduling bounded exponential backoff retries without holding DB locks across Kafka I/O.
 */
@Service
public class AdminOutboxPublishStateService {

    public static final List<String> SUPPORTED_ENFORCEMENT_EVENT_TYPES = List.of(
            OutboxEnforcementDispatchAdapter.EVENT_ADMIN_ENFORCEMENT_REQUESTED,
            ModerationDecisionPersistenceService.EVENT_ADMIN_MODERATION_DECISION_RECORDED
    );

    private static final int MAX_ERROR_LENGTH = 500;

    private final OutboxEventRepository outboxEventRepository;
    private final AdminOutboxPublisherProperties properties;
    private final Clock clock;

    public AdminOutboxPublishStateService(
            OutboxEventRepository outboxEventRepository,
            AdminOutboxPublisherProperties properties,
            Clock clock
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public List<ClaimedOutboxEvent> claimPublishBatch() {
        Instant now = clock.instant();
        List<OutboxEvent> events = outboxEventRepository.findClaimableEventsForUpdate(
                SUPPORTED_ENFORCEMENT_EVENT_TYPES,
                properties.getMaxRetries(),
                now,
                properties.getBatchSize()
        );

        List<ClaimedOutboxEvent> claimed = new ArrayList<>(events.size());
        Instant leaseUntil = now.plusSeconds(properties.getClaimLeaseSeconds());
        for (OutboxEvent event : events) {
            if (!SUPPORTED_ENFORCEMENT_EVENT_TYPES.contains(event.getEventType())) {
                continue;
            }
            UUID claimToken = UUID.randomUUID();
            event.setClaimToken(claimToken);
            event.setLockedUntil(leaseUntil);
            outboxEventRepository.save(event);

            claimed.add(new ClaimedOutboxEvent(
                    event.getId(),
                    claimToken,
                    event.getEventType(),
                    event.getAggregateType(),
                    event.getAggregateId(),
                    event.getSchemaVersion(),
                    event.getPayload(),
                    event.getCorrelationId(),
                    event.getCreatedAt()
            ));
        }
        return claimed;
    }

    @Transactional
    public MarkPublishedOutcome markPublished(UUID eventId, UUID claimToken) {
        if (eventId == null || claimToken == null) {
            return MarkPublishedOutcome.STALE_OR_NOT_FOUND;
        }
        OutboxEvent event = outboxEventRepository.findByIdForUpdate(eventId).orElse(null);
        if (event == null || event.getPublishedAt() != null || !claimToken.equals(event.getClaimToken())) {
            return MarkPublishedOutcome.STALE_OR_NOT_FOUND;
        }

        Instant now = clock.instant();
        event.setPublishedAt(now);
        event.setClaimToken(null);
        event.setLockedUntil(null);
        event.setLastError(null);
        outboxEventRepository.save(event);
        return MarkPublishedOutcome.PUBLISHED;
    }

    @Transactional
    public PublishFailureOutcome markPublishFailed(UUID eventId, UUID claimToken, String safeError) {
        if (eventId == null || claimToken == null) {
            return PublishFailureOutcome.STALE_OR_NOT_FOUND;
        }
        OutboxEvent event = outboxEventRepository.findByIdForUpdate(eventId).orElse(null);
        if (event == null || event.getPublishedAt() != null || !claimToken.equals(event.getClaimToken())) {
            return PublishFailureOutcome.STALE_OR_NOT_FOUND;
        }

        Instant now = clock.instant();
        int nextRetryCount = event.getRetryCount() + 1;
        event.setRetryCount(nextRetryCount);
        event.setClaimToken(null);
        event.setLockedUntil(null);
        event.setLastError(sanitizeError(safeError));

        if (nextRetryCount <= properties.getMaxRetries()) {
            long delayMs = computeBackoffMs(nextRetryCount);
            event.setNextAttemptAt(now.plusMillis(delayMs));
            outboxEventRepository.save(event);
            return PublishFailureOutcome.RETRY_SCHEDULED;
        }

        event.setNextAttemptAt(null);
        outboxEventRepository.save(event);
        return PublishFailureOutcome.RETRIES_EXHAUSTED;
    }

    @Transactional
    public void releaseClaim(UUID eventId, UUID claimToken) {
        if (eventId == null || claimToken == null) {
            return;
        }
        OutboxEvent event = outboxEventRepository.findByIdForUpdate(eventId).orElse(null);
        if (event == null || event.getPublishedAt() != null || !claimToken.equals(event.getClaimToken())) {
            return;
        }
        event.setClaimToken(null);
        event.setLockedUntil(null);
        outboxEventRepository.save(event);
    }

    private long computeBackoffMs(int retryAttempt) {
        long base = properties.getInitialBackoffMs();
        long max = properties.getMaxBackoffMs();
        int shift = Math.min(Math.max(retryAttempt - 1, 0), 20);
        long multiplier = 1L << shift;
        long delay;
        try {
            delay = Math.multiplyExact(base, multiplier);
        } catch (ArithmeticException ex) {
            delay = max;
        }
        return Math.min(max, Math.max(base, delay));
    }

    private String sanitizeError(String safeError) {
        if (safeError == null || safeError.isBlank()) {
            return "Kafka publish failed";
        }
        String trimmed = safeError.trim();
        return trimmed.length() > MAX_ERROR_LENGTH ? trimmed.substring(0, MAX_ERROR_LENGTH) : trimmed;
    }

    public record ClaimedOutboxEvent(
            UUID eventId,
            UUID claimToken,
            String eventType,
            String aggregateType,
            UUID aggregateId,
            int schemaVersion,
            String payloadJson,
            String correlationId,
            Instant createdAt
    ) {
    }

    public enum MarkPublishedOutcome {
        PUBLISHED,
        STALE_OR_NOT_FOUND
    }

    public enum PublishFailureOutcome {
        RETRY_SCHEDULED,
        RETRIES_EXHAUSTED,
        STALE_OR_NOT_FOUND
    }
}
