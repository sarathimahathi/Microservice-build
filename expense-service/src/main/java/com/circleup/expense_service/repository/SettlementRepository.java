package com.circleup.expense_service.repository;

import com.circleup.expense_service.entity.Settlement;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface SettlementRepository
        extends JpaRepository<Settlement, UUID> {

    List<Settlement> findByGroupIdOrderByCreatedAtDesc(String groupId);

    List<Settlement> findByFromUserId(String fromUserId);

    List<Settlement> findByToUserId(String toUserId);
}