package com.circleup.expense_service.repository;

import com.circleup.expense_service.entity.OutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OutboxEventRepository
        extends JpaRepository<OutboxEvent, UUID> {

    List<OutboxEvent> findByPublishedAtIsNullOrderByCreatedAtAsc();

    List<OutboxEvent> findByPublishedAtIsNullAndRetryCountGreaterThanEqualOrderByCreatedAtAsc(int maxRetries);

    long countByPublishedAtIsNullAndRetryCountGreaterThanEqual(int maxRetries);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE OutboxEvent e
               SET e.retryCount = 0,
                   e.nextAttemptAt = null,
                   e.lockedUntil = null,
                   e.claimToken = null
             WHERE e.id = :eventId
               AND e.publishedAt IS NULL
            """)
    int resetExhaustedForRetry(@Param("eventId") UUID eventId);

    @Query(value = """
            SELECT * FROM outbox_events
            WHERE published_at IS NULL
              AND retry_count < :maxRetries
              AND (next_attempt_at IS NULL OR next_attempt_at <= CURRENT_TIMESTAMP)
              AND (locked_until IS NULL OR locked_until <= CURRENT_TIMESTAMP)
            ORDER BY created_at ASC, id ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEvent> findClaimableEvents(
            @Param("maxRetries") int maxRetries,
            @Param("batchSize") int batchSize);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE OutboxEvent e
               SET e.publishedAt = :publishedAt,
                   e.lockedUntil = null,
                   e.claimToken = null,
                   e.lastError = null
             WHERE e.id = :eventId
               AND e.claimToken = :claimToken
               AND e.publishedAt IS NULL
            """)
    int markPublishedIfClaimMatches(
            @Param("eventId") UUID eventId,
            @Param("claimToken") UUID claimToken,
            @Param("publishedAt") Instant publishedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE OutboxEvent e
               SET e.retryCount = :retryCount,
                   e.lastError = :lastError,
                   e.nextAttemptAt = :nextAttemptAt,
                   e.lockedUntil = null,
                   e.claimToken = null
             WHERE e.id = :eventId
               AND e.claimToken = :claimToken
               AND e.publishedAt IS NULL
            """)
    int markFailedIfClaimMatches(
            @Param("eventId") UUID eventId,
            @Param("claimToken") UUID claimToken,
            @Param("retryCount") int retryCount,
            @Param("lastError") String lastError,
            @Param("nextAttemptAt") Instant nextAttemptAt);
}