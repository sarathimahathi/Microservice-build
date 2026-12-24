package com.circleup.expense_service.repository;

import com.circleup.expense_service.entity.ExpenseAdjustment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ExpenseAdjustmentRepository
        extends JpaRepository<ExpenseAdjustment, UUID> {

    List<ExpenseAdjustment> findByExpenseIdOrderByCreatedAtDesc(UUID expenseId);

    List<ExpenseAdjustment> findByExpenseIdInOrderByCreatedAtDesc(Collection<UUID> expenseIds);
}