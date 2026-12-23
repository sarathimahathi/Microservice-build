package com.circleup.expense_service.dto;

public class ExpenseAdjustmentShareResponse {

    private String userId;
    private Long shareDeltaMinor;

    public ExpenseAdjustmentShareResponse(String userId, Long shareDeltaMinor) {
        this.userId = userId;
        this.shareDeltaMinor = shareDeltaMinor;
    }

    public String getUserId() {
        return userId;
    }

    public Long getShareDeltaMinor() {
        return shareDeltaMinor;
    }
}
