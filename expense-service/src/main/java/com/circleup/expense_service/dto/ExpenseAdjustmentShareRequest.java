package com.circleup.expense_service.dto;

public class ExpenseAdjustmentShareRequest {

    private String userId;
    private Long shareDeltaMinor;

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public Long getShareDeltaMinor() {
        return shareDeltaMinor;
    }

    public void setShareDeltaMinor(Long shareDeltaMinor) {
        this.shareDeltaMinor = shareDeltaMinor;
    }
}
