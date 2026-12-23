package com.circleup.expense_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "Participant share delta inside CreateExpenseAdjustmentRequest")
public class ExpenseAdjustmentShareRequest {

    @Schema(description = "Original participant user ID", example = "user-2", maxLength = 100)
    @NotBlank
    @Size(max = 100)
    private String userId;

    @Schema(description = "Signed share delta in minor units", example = "500")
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
