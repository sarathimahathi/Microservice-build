package com.circleup.expense_service.service;

import com.circleup.expense_service.entity.OutboxEvent;
import com.circleup.expense_service.repository.OutboxEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class OutboxBatchService {

    private static final Logger log = LoggerFactory.getLogger(OutboxBatchService.class);
    private static final int MAX_ERROR_LENGTH = 1000;

    private final OutboxEventRepository outboxEventRepository;

    public OutboxBatchService(OutboxEventRepository outboxEventRepository) {
        this.outboxEventRepository = outboxEventRepository;
    }

    /**
     * Claims up to batchSize pending events inside a short transaction using FOR UPDATE SKIP LOCKED
     * and assigns a unique claimToken to each claimed event.
     */
    @Transactional
    public List<OutboxEvent> claimNextBatch(
            int batchSize,
            int maxRetries,
            long leaseSeconds) {

        List<OutboxEvent> events = outboxEventRepository.findClaimableEvents(maxRetries, batchSize);
        if (events.isEmpty()) {
            return events;
        }

        Instant lockExpiry = Instant.now().plusSeconds(leaseSeconds);
        for (OutboxEvent event : events) {
            event.setLockedUntil(lockExpiry);
            event.setClaimToken(UUID.randomUUID());
        }

        return outboxEventRepository.saveAll(events);
    }

    /**
     * Marks a single event as published after Kafka broker acknowledgement,
     * only if the current claimToken matches.
     */
    @Transactional
    public boolean markPublished(UUID eventId, UUID claimToken) {
        if (eventId == null || claimToken == null) {
            return false;
        }

        int updated = outboxEventRepository.markPublishedIfClaimMatches(
                eventId,
                claimToken,
                Instant.now()
        );

        if (updated == 0) {
            log.warn("Skipped markPublished for outbox event {} because claim token {} is stale.",
                    eventId, claimToken);
            return false;
        }
        return true;
    }

    /**
     * Records a delivery failure for a single event only if the current claimToken matches.
     */
    @Transactional
    public boolean markFailed(
            UUID eventId,
            UUID claimToken,
            String errorMessage,
            int maxRetries,
            long backoffSeconds) {

        if (eventId == null || claimToken == null) {
            return false;
        }

        Optional<OutboxEvent> optionalEvent = outboxEventRepository.findById(eventId);
        if (optionalEvent.isEmpty()) {
            return false;
        }

        OutboxEvent event = optionalEvent.get();
        if (!claimToken.equals(event.getClaimToken()) || event.getPublishedAt() != null) {
            log.warn("Skipped markFailed for outbox event {} because claim token {} is stale.",
                    eventId, claimToken);
            return false;
        }

        int currentRetries = event.getRetryCount() == null ? 0 : event.getRetryCount();
        int nextRetries = currentRetries + 1;

        Instant nextAttemptAt = null;
        if (nextRetries < maxRetries) {
            long delaySeconds = Math.max(1L, backoffSeconds * nextRetries);
            nextAttemptAt = Instant.now().plusSeconds(delaySeconds);
        }

        int updated = outboxEventRepository.markFailedIfClaimMatches(
                eventId,
                claimToken,
                nextRetries,
                truncateError(errorMessage),
                nextAttemptAt
        );

        if (updated == 0) {
            log.warn("Skipped markFailed for outbox event {} because claim token {} changed concurrently.",
                    eventId, claimToken);
            return false;
        }

        if (nextRetries >= maxRetries) {
            log.error(
                    "Outbox event {} (type={}, aggregateId={}) exhausted max retries ({}). Retaining record for inspection.",
                    eventId,
                    event.getEventType(),
                    event.getAggregateId(),
                    maxRetries
            );
        }

        return true;
    }

    @Transactional(readOnly = true)
    public List<OutboxEvent> findExhaustedEvents(int maxRetries) {
        return outboxEventRepository
                .findByPublishedAtIsNullAndRetryCountGreaterThanEqualOrderByCreatedAtAsc(maxRetries);
    }

    @Transactional(readOnly = true)
    public long countExhaustedEvents(int maxRetries) {
        return outboxEventRepository.countByPublishedAtIsNullAndRetryCountGreaterThanEqual(maxRetries);
    }

    @Transactional
    public boolean requeueExhaustedEvent(UUID eventId) {
        if (eventId == null) {
            return false;
        }
        int updated = outboxEventRepository.resetExhaustedForRetry(eventId);
        if (updated > 0) {
            log.info("Requeued exhausted outbox event {} for retry.", eventId);
            return true;
        }
        return false;
    }

    private String truncateError(String message) {
        if (message == null || message.isBlank()) {
            return "Unknown publishing error";
        }
        if (message.length() <= MAX_ERROR_LENGTH) {
            return message;
        }
        return message.substring(0, MAX_ERROR_LENGTH);
    }
}
