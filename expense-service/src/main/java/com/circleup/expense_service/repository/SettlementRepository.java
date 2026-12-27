package com.circleup.expense_service.repository;

import com.circleup.expense_service.entity.Settlement;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface SettlementRepository
        extends JpaRepository<Settlement, UUID> {

    List<Settlement> findByGroupIdOrderByCreatedAtDesc(String groupId);

    List<Settlement> findByGroupIdAndStatusOrderByCreatedAtDesc(String groupId, String status);

    List<Settlement> findByFromUserId(String fromUserId);

    List<Settlement> findByToUserId(String toUserId);

    @Query(
            value = "SELECT pg_advisory_xact_lock(hashtext('SETTLEMENT'), hashtext(:groupId))",
            nativeQuery = true
    )
    Object acquireGroupSettlementLock(@Param("groupId") String groupId);

    boolean existsByGroupIdAndFromUserIdAndToUserIdAndAmountMinorAndCurrencyAndStatusAndCreatedAtAfter(
            String groupId,
            String fromUserId,
            String toUserId,
            Long amountMinor,
            String currency,
            String status,
            Instant createdAtAfter
    );
}
