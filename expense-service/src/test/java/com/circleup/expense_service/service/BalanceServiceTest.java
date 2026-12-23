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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BalanceServiceTest {

    @Mock
    private ExpenseRepository expenseRepository;
    @Mock
    private ExpenseShareRepository shareRepository;
    @Mock
    private ExpenseAdjustmentRepository adjustmentRepository;
    @Mock
    private ExpenseAdjustmentShareRepository adjustmentShareRepository;
    @Mock
    private SettlementRepository settlementRepository;

    private BalanceService balanceService;

    @BeforeEach
    void setUp() {
        balanceService = new BalanceService(
                expenseRepository,
                shareRepository,
                adjustmentRepository,
                adjustmentShareRepository,
                settlementRepository,
                new DebtSimplificationService()
        );
    }

    @Test
    void shouldIncludeAdjustmentsAndUpdateSettlementSuggestions() {
        UUID expenseId = UUID.randomUUID();
        UUID adjustmentId = UUID.randomUUID();

        Expense expense = buildExpense(expenseId, "user-A", 10000L, "ACTIVE");
        ExpenseShare shareA = buildShare(expenseId, "user-A", 5000L);
        ExpenseShare shareB = buildShare(expenseId, "user-B", 5000L);

        ExpenseAdjustment adjustment = new ExpenseAdjustment();
        ReflectionTestUtils.setField(adjustment, "id", adjustmentId);
        adjustment.setExpenseId(expenseId);
        adjustment.setAmountDeltaMinor(2000L);

        ExpenseAdjustmentShare adjShareA = buildAdjShare(adjustmentId, "user-A", 500L);
        ExpenseAdjustmentShare adjShareB = buildAdjShare(adjustmentId, "user-B", 1500L);

        when(expenseRepository.findByGroupIdOrderByCreatedAtDesc("group-1"))
                .thenReturn(List.of(expense));
        when(shareRepository.findByExpenseId(expenseId))
                .thenReturn(List.of(shareA, shareB));
        when(adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expenseId))
                .thenReturn(List.of(adjustment));
        when(adjustmentShareRepository.findByAdjustmentId(adjustmentId))
                .thenReturn(List.of(adjShareA, adjShareB));
        when(settlementRepository.findByGroupIdOrderByCreatedAtDesc("group-1"))
                .thenReturn(List.of());

        List<BalanceResponse> balances = balanceService.calculateGroupBalances("group-1");
        Map<String, Long> byUser = balances.stream()
                .collect(Collectors.toMap(BalanceResponse::getUserId, BalanceResponse::getNetBalanceMinor));

        // user-A paid 10000 + 2000 = 12000, owes 5000 + 500 = 5500 -> +6500
        assertEquals(6500L, byUser.get("user-A"));
        // user-B owes 5000 + 1500 -> -6500
        assertEquals(-6500L, byUser.get("user-B"));

        List<SettlementSuggestionResponse> suggestions = balanceService.simplifyGroupDebts("group-1");
        assertEquals(1, suggestions.size());
        assertEquals("user-B", suggestions.get(0).fromUserId());
        assertEquals("user-A", suggestions.get(0).toUserId());
        assertEquals(6500L, suggestions.get(0).amountMinor());
    }

    @Test
    void shouldExcludeCancelledExpensesAndCancelledSettlementsFromBalances() {
        UUID activeExpenseId = UUID.randomUUID();
        UUID cancelledExpenseId = UUID.randomUUID();

        Expense activeExpense = buildExpense(activeExpenseId, "user-A", 6000L, "ACTIVE");
        Expense cancelledExpense = buildExpense(cancelledExpenseId, "user-B", 4000L, "CANCELLED");

        Settlement cancelledSettlement = new Settlement();
        ReflectionTestUtils.setField(cancelledSettlement, "id", UUID.randomUUID());
        cancelledSettlement.setGroupId("group-1");
        cancelledSettlement.setFromUserId("user-B");
        cancelledSettlement.setToUserId("user-A");
        cancelledSettlement.setAmountMinor(3000L);
        cancelledSettlement.setCurrency("INR");
        cancelledSettlement.setStatus("CANCELLED");

        when(expenseRepository.findByGroupIdOrderByCreatedAtDesc("group-1"))
                .thenReturn(List.of(activeExpense, cancelledExpense));
        when(shareRepository.findByExpenseId(activeExpenseId))
                .thenReturn(List.of(
                        buildShare(activeExpenseId, "user-A", 3000L),
                        buildShare(activeExpenseId, "user-B", 3000L)
                ));
        when(adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(activeExpenseId))
                .thenReturn(List.of());
        when(settlementRepository.findByGroupIdOrderByCreatedAtDesc("group-1"))
                .thenReturn(List.of(cancelledSettlement));

        List<BalanceResponse> balances = balanceService.calculateGroupBalances("group-1");
        Map<String, Long> byUser = balances.stream()
                .collect(Collectors.toMap(BalanceResponse::getUserId, BalanceResponse::getNetBalanceMinor));

        assertEquals(3000L, byUser.get("user-A"));
        assertEquals(-3000L, byUser.get("user-B"));
    }

    @Test
    void shouldThrowIllegalArgumentExceptionWhenBalanceAggregationOverflows() {
        UUID expense1Id = UUID.randomUUID();
        UUID expense2Id = UUID.randomUUID();

        Expense expense1 = buildExpense(expense1Id, "user-A", Long.MAX_VALUE, "ACTIVE");
        Expense expense2 = buildExpense(expense2Id, "user-A", 100L, "ACTIVE");

        when(expenseRepository.findByGroupIdOrderByCreatedAtDesc("group-1"))
                .thenReturn(List.of(expense1, expense2));
        when(shareRepository.findByExpenseId(expense1Id)).thenReturn(List.of());
        when(adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expense1Id)).thenReturn(List.of());

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> balanceService.calculateGroupBalances("group-1")
        );

        assertEquals("Balance calculation exceeds supported numeric limit", ex.getMessage());
    }

    @Test
    void shouldThrowIllegalArgumentExceptionWhenNegativeBalanceAggregationUnderflows() {
        UUID expense1Id = UUID.randomUUID();
        UUID expense2Id = UUID.randomUUID();

        Expense expense1 = buildExpense(expense1Id, "user-A", Long.MAX_VALUE, "ACTIVE");
        Expense expense2 = buildExpense(expense2Id, "user-C", 100L, "ACTIVE");

        when(expenseRepository.findByGroupIdOrderByCreatedAtDesc("group-1"))
                .thenReturn(List.of(expense1, expense2));
        when(shareRepository.findByExpenseId(expense1Id))
                .thenReturn(List.of(buildShare(expense1Id, "user-B", Long.MAX_VALUE)));
        when(adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expense1Id))
                .thenReturn(List.of());
        when(shareRepository.findByExpenseId(expense2Id))
                .thenReturn(List.of(buildShare(expense2Id, "user-B", 100L)));

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> balanceService.calculateGroupBalances("group-1")
        );

        assertEquals("Balance calculation exceeds supported numeric limit", ex.getMessage());
    }

    private Expense buildExpense(UUID id, String payer, long amount, String status) {
        Expense expense = new Expense();
        ReflectionTestUtils.setField(expense, "id", id);
        expense.setGroupId("group-1");
        expense.setPayerUserId(payer);
        expense.setAmountMinor(amount);
        expense.setCurrency("INR");
        expense.setStatus(status);
        return expense;
    }

    private ExpenseShare buildShare(UUID expenseId, String userId, long shareMinor) {
        ExpenseShare share = new ExpenseShare();
        share.setExpenseId(expenseId);
        share.setUserId(userId);
        share.setShareMinor(shareMinor);
        share.setSplitType("EQUAL");
        return share;
    }

    private ExpenseAdjustmentShare buildAdjShare(UUID adjustmentId, String userId, long delta) {
        ExpenseAdjustmentShare share = new ExpenseAdjustmentShare();
        share.setAdjustmentId(adjustmentId);
        share.setUserId(userId);
        share.setShareDeltaMinor(delta);
        return share;
    }
}
