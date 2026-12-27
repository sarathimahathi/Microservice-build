package com.circleup.expense_service.repository;

import com.circleup.expense_service.entity.ExpenseAuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface ExpenseAuditLogRepository
        extends JpaRepository<ExpenseAuditLog, UUID> {

    List<ExpenseAuditLog> findByTargetIdOrderByCreatedAtDesc(UUID targetId);

    List<ExpenseAuditLog> findByActorUserId(String actorUserId);
}