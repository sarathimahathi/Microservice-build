package com.circleup.expense_service.repository;

import com.circleup.expense_service.entity.IdempotencyRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, UUID> {

    Optional<IdempotencyRecord> findByIdempotencyKeyAndEndpoint(
            String idempotencyKey,
            String endpoint
    );

    @Query(
            value = "SELECT pg_advisory_xact_lock(hashtext(:scope), hashtext(:idempotencyKey))",
            nativeQuery = true
    )
    Object acquireTransactionLock(
            @Param("scope") String scope,
            @Param("idempotencyKey") String idempotencyKey
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM IdempotencyRecord r WHERE r.createdAt < :cutoff")
    int deleteExpiredRecords(@Param("cutoff") Instant cutoff);
}
