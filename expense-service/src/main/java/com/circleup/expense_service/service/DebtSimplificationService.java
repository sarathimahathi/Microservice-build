
package com.circleup.expense_service.service;

import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.dto.SettlementSuggestionResponse;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class DebtSimplificationService {

    public List<SettlementSuggestionResponse> simplify(
            List<BalanceResponse> balances) {

        List<SettlementSuggestionResponse> suggestions =
                new ArrayList<>();

        Map<String, List<BalanceResponse>> balancesByCurrency =
                new HashMap<>();

        // Group users by currency.
        for (BalanceResponse balance : balances) {

            if (balance.getNetBalanceMinor() == 0) {
                continue;
            }

            balancesByCurrency
                    .computeIfAbsent(
                            balance.getCurrency(),
                            key -> new ArrayList<>()
                    )
                    .add(balance);
        }

        // Simplify each currency independently.
        for (Map.Entry<String, List<BalanceResponse>> currencyEntry
                : balancesByCurrency.entrySet()) {

            String currency = currencyEntry.getKey();

            List<String> creditors = new ArrayList<>();
            List<String> debtors = new ArrayList<>();

            Map<String, Long> creditorAmounts = new HashMap<>();
            Map<String, Long> debtorAmounts = new HashMap<>();

            for (BalanceResponse balance : currencyEntry.getValue()) {

                String userId = balance.getUserId();
                long amount = balance.getNetBalanceMinor();

                if (amount > 0) {
                    creditors.add(userId);
                    creditorAmounts.put(userId, amount);
                } else {
                    debtors.add(userId);
                    debtorAmounts.put(userId, amount);
                }
            }

            int creditorIndex = 0;
            int debtorIndex = 0;

            while (creditorIndex < creditors.size()
                    && debtorIndex < debtors.size()) {

                String creditorId = creditors.get(creditorIndex);
                String debtorId = debtors.get(debtorIndex);

                long credit = creditorAmounts.get(creditorId);
                long debt = debtorAmounts.get(debtorId);

                long amount = Math.min(credit, -debt);

                suggestions.add(new SettlementSuggestionResponse(
                        debtorId,
                        creditorId,
                        currency,
                        amount
                ));

                creditorAmounts.put(creditorId, credit - amount);
                debtorAmounts.put(debtorId, debt + amount);

                if (credit - amount == 0) {
                    creditorIndex++;
                }

                if (debt + amount == 0) {
                    debtorIndex++;
                }
            }
        }

        return suggestions;
    }
}
