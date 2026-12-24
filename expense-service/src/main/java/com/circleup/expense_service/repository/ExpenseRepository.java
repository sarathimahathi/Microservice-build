package com.circleup.expense_service.repository;

import com.circleup.expense_service.entity.Expense;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface ExpenseRepository extends JpaRepository<Expense, UUID> {

    List<Expense> findByGroupIdOrderByCreatedAtDesc(String groupId);

    List<Expense> findByGroupIdAndStatusOrderByCreatedAtDesc(String groupId, String status);

    List<Expense> findByPayerUserId(String payerUserId);
}