package com.circleup.expense_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

@Schema(description = "Request payload to adjust an active expense")
public class CreateExpenseAdjustmentRequest {

    @Schema(description = "Reason for the adjustment", example = "Added delivery charge", maxLength = 500)
    @NotBlank
    @Size(max = 500)
    private String reason;

    @Schema(description = "User ID creating the adjustment", example = "user-1", maxLength = 100)
    @NotBlank
    @Size(max = 100)
    private String createdBy;

    @Schema(description = "Non-zero total amount delta in minor units (positive or negative)", example = "1000")
    @NotNull
    private Long amountDeltaMinor;

    @Schema(description = "Per-participant share deltas whose sum must equal amountDeltaMinor")
    @NotEmpty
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
