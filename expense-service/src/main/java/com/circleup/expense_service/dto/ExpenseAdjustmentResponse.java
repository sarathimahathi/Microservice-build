package com.circleup.expense_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Schema(description = "Recorded expense adjustment details")
public class ExpenseAdjustmentResponse {

    @Schema(description = "Unique adjustment ID")
    private UUID id;

    @Schema(description = "Target expense ID")
    private UUID expenseId;

    @Schema(description = "Adjustment reason", example = "Added delivery charge")
    private String reason;

    @Schema(description = "Signed adjustment amount delta in minor units", example = "1000")
    private Long amountDeltaMinor;

    @Schema(description = "Creator user ID", example = "user-1")
    private String createdBy;

    @Schema(description = "UTC creation timestamp")
    private Instant createdAt;

    @Schema(description = "Participant share deltas applied by this adjustment")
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
