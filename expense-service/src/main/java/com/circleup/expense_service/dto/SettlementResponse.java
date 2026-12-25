package com.circleup.expense_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "Recorded or cancelled settlement details")
public class SettlementResponse {

    @Schema(description = "Unique settlement ID")
    private UUID id;

    @Schema(description = "Group identifier", example = "group-101")
    private String groupId;

    @Schema(description = "Sender user ID", example = "user-2")
    private String fromUserId;

    @Schema(description = "Receiver user ID", example = "user-1")
    private String toUserId;

    @Schema(description = "Settlement amount in minor currency units", example = "5000")
    private Long amountMinor;

    @Schema(description = "3-letter uppercase currency code", example = "INR")
    private String currency;

    @Schema(description = "Settlement lifecycle status", example = "RECORDED", allowableValues = {"RECORDED", "CANCELLED"})
    private String status;

    @Schema(description = "UTC creation timestamp")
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