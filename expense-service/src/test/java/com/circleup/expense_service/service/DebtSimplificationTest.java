
package com.circleup.expense_service.service;

import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.dto.SettlementSuggestionResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DebtSimplificationTest {

    private final DebtSimplificationService service =
            new DebtSimplificationService();

    @Test
    void shouldSimplifyOneDebtorAndOneCreditor() {

        List<BalanceResponse> balances = List.of(
                new BalanceResponse("user-A", "INR", 10000L),
                new BalanceResponse("user-B", "INR", -10000L)
        );

        List<SettlementSuggestionResponse> result =
                service.simplify(balances);

        assertEquals(1, result.size());
        assertEquals("user-B", result.get(0).fromUserId());
        assertEquals("user-A", result.get(0).toUserId());
        assertEquals(10000L, result.get(0).amountMinor());
    }

    @Test
    void shouldHandleMultipleDebtorsAndCreditors() {

        List<BalanceResponse> balances = List.of(
                new BalanceResponse("user-A", "INR", 10000L),
                new BalanceResponse("user-B", "INR", 5000L),
                new BalanceResponse("user-C", "INR", -8000L),
                new BalanceResponse("user-D", "INR", -7000L)
        );

        List<SettlementSuggestionResponse> result =
                service.simplify(balances);

        assertEquals(3, result.size());

        assertEquals(8000L, result.get(0).amountMinor());
        assertEquals(2000L, result.get(1).amountMinor());
        assertEquals(5000L, result.get(2).amountMinor());
    }

    @Test
    void shouldHandleDifferentCurrenciesSeparately() {

        List<BalanceResponse> balances = List.of(
                new BalanceResponse("user-A", "INR", 5000L),
                new BalanceResponse("user-B", "INR", -5000L),
                new BalanceResponse("user-C", "USD", 2000L),
                new BalanceResponse("user-D", "USD", -2000L)
        );

        List<SettlementSuggestionResponse> result =
                service.simplify(balances);

        assertEquals(2, result.size());

        assertTrue(result.stream().anyMatch(
                s -> s.currency().equals("INR")
                        && s.amountMinor() == 5000L
        ));

        assertTrue(result.stream().anyMatch(
                s -> s.currency().equals("USD")
                        && s.amountMinor() == 2000L
        ));
    }

    @Test
    void shouldReturnNoSuggestionsWhenEveryoneIsSettled() {

        List<BalanceResponse> balances = List.of(
                new BalanceResponse("user-A", "INR", 0L),
                new BalanceResponse("user-B", "INR", 0L)
        );

        List<SettlementSuggestionResponse> result =
                service.simplify(balances);

        assertTrue(result.isEmpty());
    }
}
