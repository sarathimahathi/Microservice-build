package com.circleup.expense_service.repository;

import com.circleup.expense_service.entity.ExpenseParticipant;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface ExpenseParticipantRepository
        extends JpaRepository<ExpenseParticipant, UUID> {

    List<ExpenseParticipant> findByExpenseId(UUID expenseId);

    List<ExpenseParticipant> findByUserId(String userId);

    boolean existsByExpenseIdAndUserId(UUID expenseId, String userId);
}