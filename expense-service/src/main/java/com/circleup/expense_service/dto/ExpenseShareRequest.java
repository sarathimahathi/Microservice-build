package com.circleup.expense_service.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public class ExpenseShareRequest {

    @NotBlank
    @Size(max = 100)
    private String userId;

    @PositiveOrZero
    private Long shareMinor;

    @Min(0)
    @Max(10000)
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