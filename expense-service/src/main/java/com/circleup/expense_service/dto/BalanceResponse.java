package com.circleup.expense_service.dto;

public class BalanceResponse {

    private String userId;
    private String currency;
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