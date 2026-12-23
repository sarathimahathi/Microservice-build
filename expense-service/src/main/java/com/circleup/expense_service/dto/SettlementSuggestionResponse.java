package com.circleup.expense_service.dto;

public record SettlementSuggestionResponse(
        String fromUserId,
        String toUserId,
        String currency,
        long amountMinor
) {
}