package com.circleup.expense_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "Expense details returned by Expense Service")
public class ExpenseResponse {

    @Schema(description = "Unique expense ID")
    private UUID id;

    @Schema(description = "Group identifier", example = "group-101")
    private String groupId;

    @Schema(description = "Payer user ID", example = "user-1")
    private String payerUserId;

    @Schema(description = "Expense description", example = "Team Dinner")
    private String description;

    @Schema(description = "Original expense amount in minor units", example = "10000")
    private Long amountMinor;

    @Schema(description = "Effective amount in minor units after applying recorded adjustments", example = "12000")
    private Long effectiveAmountMinor;

    @Schema(description = "3-letter uppercase currency code", example = "INR")
    private String currency;

    @Schema(description = "Expense lifecycle status", example = "ACTIVE", allowableValues = {"ACTIVE", "CANCELLED"})
    private String status;

    @Schema(description = "UTC creation timestamp")
    private Instant createdAt;

    public ExpenseResponse() {
    }

    public ExpenseResponse(
            UUID id,
            String groupId,
            String payerUserId,
            String description,
            Long amountMinor,
            String currency,
            String status,
            Instant createdAt) {

        this(
                id,
                groupId,
                payerUserId,
                description,
                amountMinor,
                amountMinor,
                currency,
                status,
                createdAt
        );
    }

    public ExpenseResponse(
            UUID id,
            String groupId,
            String payerUserId,
            String description,
            Long amountMinor,
            Long effectiveAmountMinor,
            String currency,
            String status,
            Instant createdAt) {

        this.id = id;
        this.groupId = groupId;
        this.payerUserId = payerUserId;
        this.description = description;
        this.amountMinor = amountMinor;
        this.effectiveAmountMinor = effectiveAmountMinor;
        this.currency = currency;
        this.status = status;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public String getGroupId() { return groupId; }
    public String getPayerUserId() { return payerUserId; }
    public String getDescription() { return description; }
    public Long getAmountMinor() { return amountMinor; }
    public Long getEffectiveAmountMinor() { return effectiveAmountMinor; }
    public String getCurrency() { return currency; }
    public String getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}