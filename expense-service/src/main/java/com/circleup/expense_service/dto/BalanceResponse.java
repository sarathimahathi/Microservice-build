package com.circleup.expense_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Net group balance for a user in a given currency (positive means owed money, negative means owes money)")
public class BalanceResponse {

    @Schema(description = "User ID", example = "user-1")
    private String userId;

    @Schema(description = "3-letter uppercase currency code", example = "INR")
    private String currency;

    @Schema(description = "Net balance in minor currency units", example = "5000")
    private Long netBalanceMinor;

    public BalanceResponse(
            String userId,
            String currency,
            Long netBalanceMinor) {

        this.userId = userId;
        this.currency = currency;
        this.netBalanceMinor = netBalanceMinor;
    }

    public String getUserId() { return userId; }
    public String getCurrency() { return currency; }
    public Long getNetBalanceMinor() { return netBalanceMinor; }
}