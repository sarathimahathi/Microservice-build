package com.circleup.expense_service.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

public class CreateExpenseRequest {

    @NotBlank
    @Size(max = 100)
    private String payerUserId;

    @NotBlank
    @Size(max = 255)
    private String description;

    @NotNull
    @Positive
    private Long amountMinor;

    @NotBlank
    @Size(min = 3, max = 3)
    @Pattern(regexp = "[A-Za-z]{3}")
    private String currency;

    @NotBlank
    @Size(max = 20)
    private String splitType;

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