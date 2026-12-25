package com.circleup.media_service.service;

import com.circleup.media_service.config.OutboxPublisherProperties;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.OutboxEvent;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Manages short PostgreSQL transactions for claiming external lifecycle outbox events
 * ({@code MEDIA_READY}, {@code MEDIA_REJECTED}) via {@code FOR UPDATE SKIP LOCKED},
 * validating claim tokens before marking events published, and scheduling exponential-backoff
 * retries without holding DB locks across Kafka network I/O.
 *
 * <p>{@code MEDIA_UPLOAD_COMPLETED} is intentionally excluded and remains reserved for the
 * internal {@link MediaProcessingStateService} worker.
 */
@Service
public class OutboxPublishStateService {

    public static final String OUTBOX_EVENT_TARGET_TYPE = "OUTBOX_EVENT";
    public static final String ACTION_DLQ_FORWARDED = "OUTBOX_EVENT_DLQ_FORWARDED";

    public static final List<String> EXTERNAL_LIFECYCLE_EVENT_TYPES = List.of(
            MediaProcessingStateService.EVENT_MEDIA_READY,
            MediaProcessingStateService.EVENT_MEDIA_REJECTED,
            MediaManagementStateService.EVENT_MEDIA_DELETED
    );

    private final OutboxEventRepository outboxEventRepository;
    private final MediaAuditLogRepository mediaAuditLogRepository;
    private final ObjectMapper objectMapper;
    private final OutboxPublisherProperties properties;
    private final Clock clock;

    @Autowired
    public OutboxPublishStateService(
            OutboxEventRepository outboxEventRepository,
            MediaAuditLogRepository mediaAuditLogRepository,
            ObjectMapper objectMapper,
            OutboxPublisherProperties properties,
            Clock clock
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.mediaAuditLogRepository = mediaAuditLogRepository;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.properties = properties;
        this.clock = clock;
    }

    public OutboxPublishStateService(
            OutboxEventRepository outboxEventRepository,
            OutboxPublisherProperties properties,
            Clock clock
    ) {
        this(outboxEventRepository, null, new ObjectMapper(), properties, clock);
    }

    /**
     * Claims up to {@code batchSize} eligible external lifecycle events with a short lease.
     */
    @Transactional
    public List<ClaimedOutboxEvent> claimPublishBatch() {
        Instant now = clock.instant();
        List<OutboxEvent> events = outboxEventRepository.findClaimableExternalEventsForUpdate(
                EXTERNAL_LIFECYCLE_EVENT_TYPES,
                properties.getMaxRetries(),
                now,
                properties.getBatchSize()
        );

        List<ClaimedOutboxEvent> claimed = new ArrayList<>(events.size());
        Instant leaseUntil = now.plusSeconds(properties.getClaimLeaseSeconds());
        for (OutboxEvent event : events) {
            if (!EXTERNAL_LIFECYCLE_EVENT_TYPES.contains(event.getEventType())) {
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

    /**
     * Marks an outbox event published only if it has not yet been published and its current
     * {@code claimToken} still matches the active worker claim.
     */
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

    /**
     * Records a publish failure only if {@code claimToken} is still active. Schedules bounded
     * exponential backoff while retries remain; once exhausted, halts further claims
     * ({@code retryCount > maxRetries}) while keeping {@code publishedAt = null}.
     */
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

    /**
     * Releases un-attempted claims (without incrementing retry counters) when a batch aborts early
     * due to a broker outage or approaches the claim lease safety margin.
     */
    @Transactional
    public int releaseUnattemptedClaims(List<ClaimedOutboxEvent> unattempted) {
        if (unattempted == null || unattempted.isEmpty()) {
            return 0;
        }
        int released = 0;
        for (ClaimedOutboxEvent claimed : unattempted) {
            if (claimed.eventId() == null || claimed.claimToken() == null) {
                continue;
            }
            OutboxEvent event = outboxEventRepository.findByIdForUpdate(claimed.eventId()).orElse(null);
            if (event != null
                    && event.getPublishedAt() == null
                    && claimed.claimToken().equals(event.getClaimToken())) {
                event.setClaimToken(null);
                event.setLockedUntil(null);
                outboxEventRepository.save(event);
                released++;
            }
        }
        return released;
    }

    /**
     * Returns operational backlog counts for pending (eligible/retrying) external outbox events.
     */
    @Transactional(readOnly = true)
    public long countPendingEvents() {
        return outboxEventRepository.countPendingExternalEvents(
                EXTERNAL_LIFECYCLE_EVENT_TYPES,
                properties.getMaxRetries()
        );
    }

    /**
     * Returns the count of exhausted unpublished external outbox events requiring inspection or DLQ forwarding.
     */
    @Transactional(readOnly = true)
    public long countExhaustedEvents() {
        return outboxEventRepository.countExhaustedExternalEvents(
                EXTERNAL_LIFECYCLE_EVENT_TYPES,
                properties.getMaxRetries()
        );
    }

    /**
     * Lists exhausted unpublished external outbox events safely for operational inspection without
     * exposing full payloads or discarding rows.
     */
    @Transactional(readOnly = true)
    public Page<ExhaustedOutboxEventView> findExhaustedEvents(int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("page must be zero or positive");
        }
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("size must be between 1 and 100");
        }
        Page<OutboxEvent> events = outboxEventRepository.findExhaustedExternalEvents(
                EXTERNAL_LIFECYCLE_EVENT_TYPES,
                properties.getMaxRetries(),
                PageRequest.of(page, size)
        );
        return events.map(event -> new ExhaustedOutboxEventView(
                event.getId(),
                event.getEventType(),
                event.getAggregateType(),
                event.getAggregateId(),
                event.getRetryCount(),
                event.getLastError(),
                event.getCorrelationId(),
                event.getCreatedAt(),
                mediaAuditLogRepository != null && mediaAuditLogRepository.existsByTargetTypeAndTargetIdAndAction(
                        OUTBOX_EVENT_TARGET_TYPE, event.getId(), ACTION_DLQ_FORWARDED)
        ));
    }

    /**
     * Claims up to {@code batchSize} exhausted unpublished events not yet marked as DLQ-forwarded.
     */
    @Transactional
    public List<ClaimedDlqEvent> claimDlqBatch() {
        Instant now = clock.instant();
        List<OutboxEvent> events = outboxEventRepository.findClaimableExhaustedForDlq(
                EXTERNAL_LIFECYCLE_EVENT_TYPES,
                properties.getMaxRetries(),
                now,
                properties.getBatchSize()
        );

        List<ClaimedDlqEvent> claimed = new ArrayList<>(events.size());
        Instant leaseUntil = now.plusSeconds(properties.getClaimLeaseSeconds());
        for (OutboxEvent event : events) {
            if (!EXTERNAL_LIFECYCLE_EVENT_TYPES.contains(event.getEventType())) {
                continue;
            }
            UUID claimToken = UUID.randomUUID();
            event.setClaimToken(claimToken);
            event.setLockedUntil(leaseUntil);
            outboxEventRepository.save(event);

            ClaimedOutboxEvent outboxRecord = new ClaimedOutboxEvent(
                    event.getId(),
                    claimToken,
                    event.getEventType(),
                    event.getAggregateType(),
                    event.getAggregateId(),
                    event.getSchemaVersion(),
                    event.getPayload(),
                    event.getCorrelationId(),
                    event.getCreatedAt()
            );
            claimed.add(new ClaimedDlqEvent(outboxRecord, event.getRetryCount(), event.getLastError()));
        }
        return claimed;
    }

    /**
     * Persists idempotent DLQ forwarding completion in {@code media_audit_log} while leaving the
     * exhausted {@link OutboxEvent} row intact ({@code publishedAt = null}) for operational auditability.
     */
    @Transactional
    public MarkDlqForwardedOutcome markDlqForwarded(UUID eventId, UUID claimToken) {
        if (eventId == null || claimToken == null) {
            return MarkDlqForwardedOutcome.STALE_OR_NOT_FOUND;
        }
        if (mediaAuditLogRepository == null) {
            throw new IllegalStateException("MediaAuditLogRepository is required for idempotent DLQ tracking");
        }
        OutboxEvent event = outboxEventRepository.findByIdForUpdate(eventId).orElse(null);
        if (event == null || event.getPublishedAt() != null || !claimToken.equals(event.getClaimToken())) {
            return MarkDlqForwardedOutcome.STALE_OR_NOT_FOUND;
        }

        event.setClaimToken(null);
        event.setLockedUntil(null);
        outboxEventRepository.save(event);

        if (mediaAuditLogRepository.existsByTargetTypeAndTargetIdAndAction(
                OUTBOX_EVENT_TARGET_TYPE, event.getId(), ACTION_DLQ_FORWARDED)) {
            return MarkDlqForwardedOutcome.ALREADY_FORWARDED;
        }

        MediaAuditLog auditLog = new MediaAuditLog();
        auditLog.setGroupId(extractGroupIdSafely(event.getPayload()));
        auditLog.setActorUserId("SYSTEM");
        auditLog.setAction(ACTION_DLQ_FORWARDED);
        auditLog.setTargetType(OUTBOX_EVENT_TARGET_TYPE);
        auditLog.setTargetId(event.getId());
        auditLog.setReason("Forwarded exhausted outbox event to DLQ after " + event.getRetryCount() + " attempts");
        auditLog.setCreatedAt(clock.instant());
        mediaAuditLogRepository.save(auditLog);
        return MarkDlqForwardedOutcome.FORWARDED;
    }

    private String extractGroupIdSafely(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(payloadJson);
            if (root != null && root.hasNonNull("groupId")) {
                String groupId = root.get("groupId").asString();
                if (groupId != null && !groupId.isBlank() && groupId.length() <= 100) {
                    return groupId;
                }
            }
        } catch (JacksonException ignored) {
            return null;
        }
        return null;
    }

    long computeBackoffMs(int retryAttempt) {
        long delay = properties.getInitialBackoffMs();
        long max = properties.getMaxBackoffMs();
        for (int i = 1; i < retryAttempt; i++) {
            if (delay >= max / 2) {
                return max;
            }
            delay *= 2;
        }
        return Math.min(delay, max);
    }

    private String sanitizeError(String error) {
        if (error == null || error.isBlank()) {
            return "Kafka publish failed";
        }
        String trimmed = error.trim();
        return trimmed.length() > 500 ? trimmed.substring(0, 500) : trimmed;
    }

    public record ClaimedOutboxEvent(
            UUID eventId,
            UUID claimToken,
            String eventType,
            String aggregateType,
            UUID aggregateId,
            Integer schemaVersion,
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

    public record ExhaustedOutboxEventView(
            UUID eventId,
            String eventType,
            String aggregateType,
            UUID aggregateId,
            int retryCount,
            String lastError,
            String correlationId,
            Instant createdAt,
            boolean dlqForwarded
    ) {
    }

    public record ClaimedDlqEvent(
            ClaimedOutboxEvent event,
            int retryCount,
            String lastError
    ) {
    }

    public enum MarkDlqForwardedOutcome {
        FORWARDED,
        ALREADY_FORWARDED,
        STALE_OR_NOT_FOUND
    }
}
