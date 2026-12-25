package com.circleup.expense_service.repository;

import com.circleup.expense_service.entity.ExpenseShare;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ExpenseShareRepository
        extends JpaRepository<ExpenseShare, UUID> {

    List<ExpenseShare> findByExpenseId(UUID expenseId);

    List<ExpenseShare> findByExpenseIdIn(Collection<UUID> expenseIds);

    List<ExpenseShare> findByUserId(String userId);
}