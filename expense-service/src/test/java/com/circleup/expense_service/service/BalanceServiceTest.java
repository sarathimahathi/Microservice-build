package com.circleup.expense_service.service;

import com.circleup.expense_service.client.GroupMembershipClient;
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
import com.circleup.expense_service.security.AuthenticatedUserProvider;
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
    @Mock
    private AuthenticatedUserProvider authenticatedUserProvider;
    @Mock
    private GroupMembershipClient groupMembershipClient;

    private BalanceService balanceService;

    @BeforeEach
    void setUp() {
        when(authenticatedUserProvider.getCurrentUserId()).thenReturn("user-A");
        balanceService = new BalanceService(
                expenseRepository,
                shareRepository,
                adjustmentRepository,
                adjustmentShareRepository,
                settlementRepository,
                new DebtSimplificationService(),
                authenticatedUserProvider,
                groupMembershipClient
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

        when(expenseRepository.findByGroupIdAndStatusOrderByCreatedAtDesc("group-1", "ACTIVE"))
                .thenReturn(List.of(expense));
        when(shareRepository.findByExpenseIdIn(List.of(expenseId)))
                .thenReturn(List.of(shareA, shareB));
        when(adjustmentRepository.findByExpenseIdInOrderByCreatedAtDesc(List.of(expenseId)))
                .thenReturn(List.of(adjustment));
        when(adjustmentShareRepository.findByAdjustmentIdIn(List.of(adjustmentId)))
                .thenReturn(List.of(adjShareA, adjShareB));
        when(settlementRepository.findByGroupIdAndStatusOrderByCreatedAtDesc("group-1", "RECORDED"))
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

        Expense activeExpense = buildExpense(activeExpenseId, "user-A", 6000L, "ACTIVE");

        when(expenseRepository.findByGroupIdAndStatusOrderByCreatedAtDesc("group-1", "ACTIVE"))
                .thenReturn(List.of(activeExpense));
        when(shareRepository.findByExpenseIdIn(List.of(activeExpenseId)))
                .thenReturn(List.of(
                        buildShare(activeExpenseId, "user-A", 3000L),
                        buildShare(activeExpenseId, "user-B", 3000L)
                ));
        when(adjustmentRepository.findByExpenseIdInOrderByCreatedAtDesc(List.of(activeExpenseId)))
                .thenReturn(List.of());
        when(settlementRepository.findByGroupIdAndStatusOrderByCreatedAtDesc("group-1", "RECORDED"))
                .thenReturn(List.of());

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

        when(expenseRepository.findByGroupIdAndStatusOrderByCreatedAtDesc("group-1", "ACTIVE"))
                .thenReturn(List.of(expense1, expense2));
        when(shareRepository.findByExpenseIdIn(List.of(expense1Id, expense2Id))).thenReturn(List.of());
        when(adjustmentRepository.findByExpenseIdInOrderByCreatedAtDesc(List.of(expense1Id, expense2Id)))
                .thenReturn(List.of());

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

        when(expenseRepository.findByGroupIdAndStatusOrderByCreatedAtDesc("group-1", "ACTIVE"))
                .thenReturn(List.of(expense1, expense2));
        when(shareRepository.findByExpenseIdIn(List.of(expense1Id, expense2Id)))
                .thenReturn(List.of(
                        buildShare(expense1Id, "user-B", Long.MAX_VALUE),
                        buildShare(expense2Id, "user-B", 100L)
                ));
        when(adjustmentRepository.findByExpenseIdInOrderByCreatedAtDesc(List.of(expense1Id, expense2Id)))
                .thenReturn(List.of());

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> balanceService.calculateGroupBalances("group-1")
        );

        assertEquals("Balance calculation exceeds supported numeric limit", ex.getMessage());
    }

    @Test
    void shouldExcludeFullySettledZeroBalancesAndKeepPartialBalancesAccurate() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, "user-A", 9000L, "ACTIVE");

        Settlement fullSettlementB = new Settlement();
        ReflectionTestUtils.setField(fullSettlementB, "id", UUID.randomUUID());
        fullSettlementB.setGroupId("group-1");
        fullSettlementB.setFromUserId("user-B");
        fullSettlementB.setToUserId("user-A");
        fullSettlementB.setAmountMinor(3000L);
        fullSettlementB.setCurrency("INR");
        fullSettlementB.setStatus("RECORDED");

        Settlement partialSettlementC = new Settlement();
        ReflectionTestUtils.setField(partialSettlementC, "id", UUID.randomUUID());
        partialSettlementC.setGroupId("group-1");
        partialSettlementC.setFromUserId("user-C");
        partialSettlementC.setToUserId("user-A");
        partialSettlementC.setAmountMinor(1000L);
        partialSettlementC.setCurrency("INR");
        partialSettlementC.setStatus("RECORDED");

        when(expenseRepository.findByGroupIdAndStatusOrderByCreatedAtDesc("group-1", "ACTIVE"))
                .thenReturn(List.of(expense));
        when(shareRepository.findByExpenseIdIn(List.of(expenseId)))
                .thenReturn(List.of(
                        buildShare(expenseId, "user-A", 3000L),
                        buildShare(expenseId, "user-B", 3000L),
                        buildShare(expenseId, "user-C", 3000L)
                ));
        when(adjustmentRepository.findByExpenseIdInOrderByCreatedAtDesc(List.of(expenseId)))
                .thenReturn(List.of());
        when(settlementRepository.findByGroupIdAndStatusOrderByCreatedAtDesc("group-1", "RECORDED"))
                .thenReturn(List.of(fullSettlementB, partialSettlementC));

        List<BalanceResponse> balances = balanceService.calculateGroupBalances("group-1");
        Map<String, Long> byUser = balances.stream()
                .collect(Collectors.toMap(BalanceResponse::getUserId, BalanceResponse::getNetBalanceMinor));

        // user-B paid full 3000 debt -> net 0 and excluded.
        assertFalse(byUser.containsKey("user-B"));
        assertEquals(2000L, byUser.get("user-A"));
        assertEquals(-2000L, byUser.get("user-C"));
        assertEquals(0L, balances.stream().mapToLong(BalanceResponse::getNetBalanceMinor).sum());
    }

    @Test
    void shouldReturnEmptyBalancesWhenAllMembersAreFullySettled() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, "user-A", 4000L, "ACTIVE");

        Settlement fullSettlement = new Settlement();
        ReflectionTestUtils.setField(fullSettlement, "id", UUID.randomUUID());
        fullSettlement.setGroupId("group-1");
        fullSettlement.setFromUserId("user-B");
        fullSettlement.setToUserId("user-A");
        fullSettlement.setAmountMinor(2000L);
        fullSettlement.setCurrency("INR");
        fullSettlement.setStatus("RECORDED");

        when(expenseRepository.findByGroupIdAndStatusOrderByCreatedAtDesc("group-1", "ACTIVE"))
                .thenReturn(List.of(expense));
        when(shareRepository.findByExpenseIdIn(List.of(expenseId)))
                .thenReturn(List.of(
                        buildShare(expenseId, "user-A", 2000L),
                        buildShare(expenseId, "user-B", 2000L)
                ));
        when(adjustmentRepository.findByExpenseIdInOrderByCreatedAtDesc(List.of(expenseId)))
                .thenReturn(List.of());
        when(settlementRepository.findByGroupIdAndStatusOrderByCreatedAtDesc("group-1", "RECORDED"))
                .thenReturn(List.of(fullSettlement));

        assertTrue(balanceService.calculateGroupBalances("group-1").isEmpty());
        assertTrue(balanceService.simplifyGroupDebts("group-1").isEmpty());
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
