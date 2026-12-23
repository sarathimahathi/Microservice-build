package com.circleup.expense_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

@Schema(description = "Request payload to create a group expense")
public class CreateExpenseRequest {

    @Schema(description = "User ID of the person who paid", example = "user-1", maxLength = 100)
    @NotBlank
    @Size(max = 100)
    private String payerUserId;

    @Schema(description = "Short expense description", example = "Team Dinner", maxLength = 255)
    @NotBlank
    @Size(max = 255)
    private String description;

    @Schema(description = "Total expense amount in minor currency units (positive integer)", example = "10000", minimum = "1")
    @NotNull
    @Positive
    private Long amountMinor;

    @Schema(description = "3-letter ISO currency code", example = "INR", minLength = 3, maxLength = 3)
    @NotBlank
    @Size(min = 3, max = 3)
    @Pattern(regexp = "[A-Za-z]{3}")
    private String currency;

    @Schema(description = "Split strategy", example = "EQUAL", allowableValues = {"EQUAL", "CUSTOM", "PERCENTAGE"})
    @NotBlank
    @Size(max = 20)
    private String splitType;

    @Schema(description = "Participant share entries")
    @NotEmpty
    @Valid
    private List<@NotNull @Valid ExpenseShareRequest> shares;

    public String getPayerUserId() {
        return payerUserId;
    }

    public void setPayerUserId(String payerUserId) {
        this.payerUserId = payerUserId;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Long getAmountMinor() {
        return amountMinor;
    }

    public void setAmountMinor(Long amountMinor) {
        this.amountMinor = amountMinor;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public String getSplitType() {
        return splitType;
    }

    public void setSplitType(String splitType) {
        this.splitType = splitType;
    }

    public List<ExpenseShareRequest> getShares() {
        return shares;
    }

    public void setShares(List<ExpenseShareRequest> shares) {
        this.shares = shares;
    }
}