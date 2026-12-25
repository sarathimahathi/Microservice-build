package com.circleup.admin_service.repository;

import com.circleup.admin_service.entity.OutboxEvent;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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

    List<OutboxEvent> findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(String aggregateType, UUID aggregateId);

    boolean existsByAggregateTypeAndAggregateIdAndEventType(String aggregateType, UUID aggregateId, String eventType);

    /**
     * Claims eligible unpublished enforcement outbox events within retry budget using
     * PostgreSQL {@code FOR UPDATE SKIP LOCKED} so concurrent workers never claim the same row.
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
    List<OutboxEvent> findClaimableEventsForUpdate(
            @Param("eventTypes") Collection<String> eventTypes,
            @Param("maxRetries") int maxRetries,
            @Param("now") Instant now,
            @Param("limit") int limit
    );
}
