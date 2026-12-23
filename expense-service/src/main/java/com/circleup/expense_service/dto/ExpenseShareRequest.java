package com.circleup.expense_service.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public class ExpenseShareRequest {

    @NotBlank
    private String userId;

    @NotNull
    @PositiveOrZero
    private Long shareMinor;

    private Integer percentageBasisPoints;

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public Long getShareMinor() {
        return shareMinor;
    }

    public void setShareMinor(Long shareMinor) {
        this.shareMinor = shareMinor;
    }

    public Integer getPercentageBasisPoints() {
        return percentageBasisPoints;
    }

    public void setPercentageBasisPoints(Integer percentageBasisPoints) {
        this.percentageBasisPoints = percentageBasisPoints;
    }
}