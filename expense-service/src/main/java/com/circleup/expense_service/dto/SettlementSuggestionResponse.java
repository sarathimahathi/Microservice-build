package com.circleup.expense_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Simplified payment suggestion to settle group balances")
public record SettlementSuggestionResponse(
        @Schema(description = "User ID who should pay", example = "user-2")
        String fromUserId,
        @Schema(description = "User ID who should receive", example = "user-1")
        String toUserId,
        @Schema(description = "3-letter uppercase currency code", example = "INR")
        String currency,
        @Schema(description = "Suggested transfer amount in minor currency units", example = "5000")
        long amountMinor
) {
}