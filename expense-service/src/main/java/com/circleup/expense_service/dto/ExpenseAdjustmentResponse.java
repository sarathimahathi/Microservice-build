package com.circleup.expense_service.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public class ExpenseAdjustmentResponse {

    private UUID id;
    private UUID expenseId;
    private String reason;
    private Long amountDeltaMinor;
    private String createdBy;
    private Instant createdAt;
    private List<ExpenseAdjustmentShareResponse> shares;

    public ExpenseAdjustmentResponse(
            UUID id,
            UUID expenseId,
            String reason,
            Long amountDeltaMinor,
            String createdBy,
            Instant createdAt,
            List<ExpenseAdjustmentShareResponse> shares) {

        this.id = id;
        this.expenseId = expenseId;
        this.reason = reason;
        this.amountDeltaMinor = amountDeltaMinor;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
        this.shares = shares;
    }

    public UUID getId() {
        return id;
    }

    public UUID getExpenseId() {
        return expenseId;
    }

    public String getReason() {
        return reason;
    }

    public Long getAmountDeltaMinor() {
        return amountDeltaMinor;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public List<ExpenseAdjustmentShareResponse> getShares() {
        return shares;
    }
}
