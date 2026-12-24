package com.circleup.expense_service.repository;

import com.circleup.expense_service.entity.ExpenseAdjustmentShare;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ExpenseAdjustmentShareRepository
        extends JpaRepository<ExpenseAdjustmentShare, UUID> {

    List<ExpenseAdjustmentShare> findByAdjustmentId(UUID adjustmentId);

    List<ExpenseAdjustmentShare> findByAdjustmentIdIn(Collection<UUID> adjustmentIds);
}
