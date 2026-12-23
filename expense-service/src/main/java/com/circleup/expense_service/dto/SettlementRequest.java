package com.circleup.expense_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

@Schema(description = "Request payload to record a settlement payment between two group members")
public class SettlementRequest {

    @Schema(description = "User ID sending the payment", example = "user-2", maxLength = 100)
    @NotBlank
    @Size(max = 100)
    private String fromUserId;

    @Schema(description = "User ID receiving the payment (must differ from fromUserId)", example = "user-1", maxLength = 100)
    @NotBlank
    @Size(max = 100)
    private String toUserId;

    @Schema(description = "Positive settlement amount in minor currency units", example = "5000", minimum = "1")
    @NotNull
    @Positive
    private Long amountMinor;

    @Schema(description = "3-letter ISO currency code", example = "INR", minLength = 3, maxLength = 3)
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