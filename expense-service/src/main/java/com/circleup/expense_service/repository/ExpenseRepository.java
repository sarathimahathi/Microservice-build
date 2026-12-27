package com.circleup.expense_service.repository;

import com.circleup.expense_service.entity.Expense;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExpenseRepository extends JpaRepository<Expense, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM Expense e WHERE e.id = :id")
    Optional<Expense> findByIdForUpdate(@Param("id") UUID id);

    List<Expense> findByGroupIdOrderByCreatedAtDesc(String groupId);

    List<Expense> findByGroupIdAndStatusOrderByCreatedAtDesc(String groupId, String status);

    List<Expense> findByPayerUserId(String payerUserId);
}