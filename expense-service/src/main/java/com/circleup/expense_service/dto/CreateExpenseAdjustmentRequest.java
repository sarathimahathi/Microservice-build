package com.circleup.expense_service.dto;

import java.util.List;

public class CreateExpenseAdjustmentRequest {

    private String reason;
    private String createdBy;
    private Long amountDeltaMinor;
    private List<ExpenseAdjustmentShareRequest> shares;

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public Long getAmountDeltaMinor() {
        return amountDeltaMinor;
    }

    public void setAmountDeltaMinor(Long amountDeltaMinor) {
        this.amountDeltaMinor = amountDeltaMinor;
    }

    public List<ExpenseAdjustmentShareRequest> getShares() {
        return shares;
    }

    public void setShares(List<ExpenseAdjustmentShareRequest> shares) {
        this.shares = shares;
    }
}
