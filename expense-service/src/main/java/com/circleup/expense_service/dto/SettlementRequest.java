package com.circleup.expense_service.dto;

import jakarta.validation.constraints.*;

public class SettlementRequest {

    @NotBlank
    @Size(max = 100)
    private String fromUserId;

    @NotBlank
    @Size(max = 100)
    private String toUserId;

    @NotNull
    @Positive
    private Long amountMinor;

    @NotBlank
    @Size(min = 3, max = 3)
    @Pattern(regexp = "[A-Za-z]{3}")
    private String currency;

    public String getFromUserId() { return fromUserId; }
    public void setFromUserId(String fromUserId) { this.fromUserId = fromUserId; }

    public String getToUserId() { return toUserId; }
    public void setToUserId(String toUserId) { this.toUserId = toUserId; }

    public Long getAmountMinor() { return amountMinor; }
    public void setAmountMinor(Long amountMinor) { this.amountMinor = amountMinor; }

    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
}