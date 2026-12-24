package com.circleup.media_service.repository;

import com.circleup.media_service.entity.OutboxEvent;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link OutboxEvent}.
 */
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM OutboxEvent o WHERE o.id = :id")
    Optional<OutboxEvent> findByIdForUpdate(@Param("id") UUID id);

    List<OutboxEvent> findByPublishedAtIsNullOrderByCreatedAtAsc();

    List<OutboxEvent> findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(String aggregateType, UUID aggregateId);

    boolean existsByAggregateTypeAndAggregateIdAndEventType(String aggregateType, UUID aggregateId, String eventType);

    /**
     * Claims eligible unpublished outbox events using PostgreSQL {@code FOR UPDATE SKIP LOCKED}
     * so concurrent workers never claim or process the same event simultaneously.
     */
    @Query(
            value = "SELECT * FROM outbox_events "
                    + "WHERE event_type = :eventType "
                    + "AND published_at IS NULL "
                    + "AND (next_attempt_at IS NULL OR next_attempt_at <= :now) "
                    + "AND (locked_until IS NULL OR locked_until < :now) "
                    + "ORDER BY next_attempt_at ASC NULLS FIRST, created_at ASC, id ASC "
                    + "LIMIT :limit "
                    + "FOR UPDATE SKIP LOCKED",
            nativeQuery = true
    )
    List<OutboxEvent> findClaimableEventsForUpdate(
            @Param("eventType") String eventType,
            @Param("now") Instant now,
            @Param("limit") int limit
    );

    /**
     * Claims eligible external lifecycle outbox events ({@code MEDIA_READY}, {@code MEDIA_REJECTED})
     * within the retry budget using {@code FOR UPDATE SKIP LOCKED}. Internal processing events
     * ({@code MEDIA_UPLOAD_COMPLETED}) and exhausted failures ({@code retry_count > maxRetries}) are excluded.
     */
    @Query(
            value = "SELECT * FROM outbox_events "
                    + "WHERE event_type IN (:eventTypes) "
                    + "AND published_at IS NULL "
                    + "AND retry_count <= :maxRetries "
                    + "AND (next_attempt_at IS NULL OR next_attempt_at <= :now) "
                    + "AND (locked_until IS NULL OR locked_until < :now) "
                    + "ORDER BY next_attempt_at ASC NULLS FIRST, created_at ASC, id ASC "
                    + "LIMIT :limit "
                    + "FOR UPDATE SKIP LOCKED",
            nativeQuery = true
    )
    List<OutboxEvent> findClaimableExternalEventsForUpdate(
            @Param("eventTypes") Collection<String> eventTypes,
            @Param("maxRetries") int maxRetries,
            @Param("now") Instant now,
            @Param("limit") int limit
    );

    @Query(
            "SELECT COUNT(o) FROM OutboxEvent o "
                    + "WHERE o.eventType IN (:eventTypes) "
                    + "AND o.publishedAt IS NULL "
                    + "AND o.retryCount <= :maxRetries"
    )
    long countPendingExternalEvents(
            @Param("eventTypes") Collection<String> eventTypes,
            @Param("maxRetries") int maxRetries
    );

    @Query(
            "SELECT COUNT(o) FROM OutboxEvent o "
                    + "WHERE o.eventType IN (:eventTypes) "
                    + "AND o.publishedAt IS NULL "
                    + "AND o.retryCount > :maxRetries"
    )
    long countExhaustedExternalEvents(
            @Param("eventTypes") Collection<String> eventTypes,
            @Param("maxRetries") int maxRetries
    );

    @Query(
            "SELECT o FROM OutboxEvent o "
                    + "WHERE o.eventType IN (:eventTypes) "
                    + "AND o.publishedAt IS NULL "
                    + "AND o.retryCount > :maxRetries "
                    + "ORDER BY o.createdAt ASC, o.id ASC"
    )
    Page<OutboxEvent> findExhaustedExternalEvents(
            @Param("eventTypes") Collection<String> eventTypes,
            @Param("maxRetries") int maxRetries,
            Pageable pageable
    );

    /**
     * Claims exhausted unpublished external lifecycle outbox events that have not yet been
     * recorded as forwarded to the DLQ in {@code media_audit_log}, without discarding the row.
     */
    @Query(
            value = "SELECT o.* FROM outbox_events o "
                    + "WHERE o.event_type IN (:eventTypes) "
                    + "AND o.published_at IS NULL "
                    + "AND o.retry_count > :maxRetries "
                    + "AND (o.locked_until IS NULL OR o.locked_until < :now) "
                    + "AND NOT EXISTS ("
                    + "    SELECT 1 FROM media_audit_log mal "
                    + "    WHERE mal.target_type = 'OUTBOX_EVENT' "
                    + "    AND mal.target_id = o.id "
                    + "    AND mal.action = 'OUTBOX_EVENT_DLQ_FORWARDED'"
                    + ") "
                    + "ORDER BY o.created_at ASC, o.id ASC "
                    + "LIMIT :limit "
                    + "FOR UPDATE SKIP LOCKED",
            nativeQuery = true
    )
    List<OutboxEvent> findClaimableExhaustedForDlq(
            @Param("eventTypes") Collection<String> eventTypes,
            @Param("maxRetries") int maxRetries,
            @Param("now") Instant now,
            @Param("limit") int limit
    );
}
