
package com.circleup.expense_service.service;

import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.dto.SettlementSuggestionResponse;
import com.circleup.expense_service.entity.Expense;
import com.circleup.expense_service.entity.ExpenseAdjustment;
import com.circleup.expense_service.entity.ExpenseAdjustmentShare;
import com.circleup.expense_service.entity.ExpenseShare;
import com.circleup.expense_service.entity.Settlement;
import com.circleup.expense_service.repository.ExpenseAdjustmentRepository;
import com.circleup.expense_service.repository.ExpenseAdjustmentShareRepository;
import com.circleup.expense_service.repository.ExpenseRepository;
import com.circleup.expense_service.repository.ExpenseShareRepository;
import com.circleup.expense_service.repository.SettlementRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class BalanceService {

    private final DebtSimplificationService debtSimplificationService;
    private final ExpenseRepository expenseRepository;
    private final ExpenseShareRepository shareRepository;
    private final ExpenseAdjustmentRepository adjustmentRepository;
    private final ExpenseAdjustmentShareRepository adjustmentShareRepository;
    private final SettlementRepository settlementRepository;

    public BalanceService(
            ExpenseRepository expenseRepository,
            ExpenseShareRepository shareRepository,
            ExpenseAdjustmentRepository adjustmentRepository,
            ExpenseAdjustmentShareRepository adjustmentShareRepository,
            SettlementRepository settlementRepository,
            DebtSimplificationService debtSimplificationService) {

        this.expenseRepository = expenseRepository;
        this.shareRepository = shareRepository;
        this.adjustmentRepository = adjustmentRepository;
        this.adjustmentShareRepository = adjustmentShareRepository;
        this.settlementRepository = settlementRepository;
        this.debtSimplificationService = debtSimplificationService;
    }

    @Transactional(readOnly = true)
    public List<BalanceResponse> calculateGroupBalances(String groupId) {

        if (groupId == null || groupId.isBlank()) {
            throw new IllegalArgumentException("Group ID is required");
        }
        String normalizedGroupId = groupId.trim();
        if (normalizedGroupId.length() > 100) {
            throw new IllegalArgumentException("Group ID must not exceed 100 characters");
        }

        // currency -> userId -> net balance
        Map<String, Map<String, Long>> balances = new HashMap<>();

        // 1. Calculate credits and shares for active expenses.
        List<Expense> expenses =
                expenseRepository.findByGroupIdOrderByCreatedAtDesc(normalizedGroupId);

        for (Expense expense : expenses) {

            if (!"ACTIVE".equals(expense.getStatus())) {
                continue;
            }

            String currency = expense.getCurrency();

            // The payer receives credit for the full amount paid.
            addBalance(
                    balances,
                    currency,
                    expense.getPayerUserId(),
                    expense.getAmountMinor()
            );

            // Each participant is debited their share.
            List<ExpenseShare> shares =
                    shareRepository.findByExpenseId(expense.getId());

            for (ExpenseShare share : shares) {
                addBalance(
                        balances,
                        currency,
                        share.getUserId(),
                        safeNegate(share.getShareMinor())
                );
            }

            // Apply valid expense adjustments for this active expense.
            List<ExpenseAdjustment> adjustments =
                    adjustmentRepository
                            .findByExpenseIdOrderByCreatedAtDesc(expense.getId());

            for (ExpenseAdjustment adjustment : adjustments) {
                addBalance(
                        balances,
                        currency,
                        expense.getPayerUserId(),
                        adjustment.getAmountDeltaMinor()
                );

                List<ExpenseAdjustmentShare> adjustmentShares =
                        adjustmentShareRepository
                                .findByAdjustmentId(adjustment.getId());

                for (ExpenseAdjustmentShare adjustmentShare : adjustmentShares) {
                    addBalance(
                            balances,
                            currency,
                            adjustmentShare.getUserId(),
                            safeNegate(adjustmentShare.getShareDeltaMinor())
                    );
                }
            }
        }

        // 2. Adjust balances using recorded settlements.
        List<Settlement> settlements =
                settlementRepository
                        .findByGroupIdOrderByCreatedAtDesc(normalizedGroupId);

        for (Settlement settlement : settlements) {

            if (!"RECORDED".equals(settlement.getStatus())) {
                continue;
            }

            String currency = settlement.getCurrency();
            long amount = settlement.getAmountMinor();

            // Sender paid money: their outstanding debt decreases.
            addBalance(
                    balances,
                    currency,
                    settlement.getFromUserId(),
                    amount
            );

            // Receiver received money: the amount owed to them decreases.
            addBalance(
                    balances,
                    currency,
                    settlement.getToUserId(),
                    safeNegate(amount)
            );
        }

        // 3. Convert calculated balances into response DTOs.
        List<BalanceResponse> result = new ArrayList<>();

        for (Map.Entry<String, Map<String, Long>> currencyEntry
                : balances.entrySet()) {

            String currency = currencyEntry.getKey();

            for (Map.Entry<String, Long> userEntry
                    : currencyEntry.getValue().entrySet()) {

                result.add(new BalanceResponse(
                        userEntry.getKey(),
                        currency,
                        userEntry.getValue()
                ));
            }
        }

        return result;
    }

    private void addBalance(
            Map<String, Map<String, Long>> balances,
            String currency,
            String userId,
            long amount) {

        Map<String, Long> userBalances =
                balances.computeIfAbsent(
                        currency,
                        key -> new HashMap<>()
                );

        userBalances.merge(
                userId,
                amount,
                this::safeAdd
        );
    }

    private long safeAdd(long a, long b) {
        try {
            return Math.addExact(a, b);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException(
                    "Balance calculation exceeds supported numeric limit");
        }
    }

    private long safeNegate(long value) {
        try {
            return Math.negateExact(value);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException(
                    "Balance calculation exceeds supported numeric limit");
        }
    }

    // 4. Generate simplified settlement suggestions.
    @Transactional(readOnly = true)
    public List<SettlementSuggestionResponse> simplifyGroupDebts(String groupId) {

        List<BalanceResponse> balances = calculateGroupBalances(groupId);

        return debtSimplificationService.simplify(balances);
    }
}
