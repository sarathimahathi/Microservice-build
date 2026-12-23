package com.circleup.expense_service.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class ExpenseAdjustmentShareRequest {

    @NotBlank
    @Size(max = 100)
    private String userId;

    @NotNull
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
