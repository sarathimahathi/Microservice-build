package com.circleup.expense_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

@Schema(description = "Participant share entry inside CreateExpenseRequest")
public class ExpenseShareRequest {

    @Schema(description = "Participant user ID", example = "user-2", maxLength = 100)
    @NotBlank
    @Size(max = 100)
    private String userId;

    @Schema(description = "Share amount in minor units (required for CUSTOM splits; omitted/ignored for EQUAL and PERCENTAGE)", example = "5000", minimum = "0", nullable = true)
    @PositiveOrZero
    private Long shareMinor;

    @Schema(description = "Percentage in basis points (required for PERCENTAGE splits; 10000 = 100%)", example = "5000", minimum = "0", maximum = "10000", nullable = true)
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