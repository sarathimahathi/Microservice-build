package com.circleup.expense_service.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public class CreateExpenseAdjustmentRequest {

    @NotBlank
    private String reason;

    @NotBlank
    @Size(max = 100)
    private String createdBy;

    @NotNull
    private Long amountDeltaMinor;

    @NotEmpty
    @Valid
    private List<@NotNull @Valid ExpenseAdjustmentShareRequest> shares;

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
