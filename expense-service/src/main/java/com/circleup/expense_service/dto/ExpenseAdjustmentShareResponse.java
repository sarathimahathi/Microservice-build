package com.circleup.expense_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Recorded participant share delta")
public class ExpenseAdjustmentShareResponse {

    @Schema(description = "Participant user ID", example = "user-2")
    private String userId;

    @Schema(description = "Signed share delta in minor units", example = "500")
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
