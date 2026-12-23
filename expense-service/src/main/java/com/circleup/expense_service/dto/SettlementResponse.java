package com.circleup.expense_service.dto;

import java.time.Instant;
import java.util.UUID;

public class SettlementResponse {

    private UUID id;
    private String groupId;
    private String fromUserId;
    private String toUserId;
    private Long amountMinor;
    private String currency;
    private String status;
    private Instant createdAt;

    public SettlementResponse() {
    }

    public SettlementResponse(
            UUID id,
            String groupId,
            String fromUserId,
            String toUserId,
            Long amountMinor,
            String currency,
            String status,
            Instant createdAt) {

        this.id = id;
        this.groupId = groupId;
        this.fromUserId = fromUserId;
        this.toUserId = toUserId;
        this.amountMinor = amountMinor;
        this.currency = currency;
        this.status = status;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public String getGroupId() { return groupId; }
    public String getFromUserId() { return fromUserId; }
    public String getToUserId() { return toUserId; }
    public Long getAmountMinor() { return amountMinor; }
    public String getCurrency() { return currency; }
    public String getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}