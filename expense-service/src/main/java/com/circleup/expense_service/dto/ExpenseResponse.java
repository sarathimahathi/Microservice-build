package com.circleup.expense_service.dto;

import java.time.Instant;
import java.util.UUID;

public class ExpenseResponse {

    private UUID id;
    private String groupId;
    private String payerUserId;
    private String description;
    private Long amountMinor;
    private Long effectiveAmountMinor;
    private String currency;
    private String status;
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