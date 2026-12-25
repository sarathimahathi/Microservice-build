package com.circleup.expense_service.integration;

import com.circleup.expense_service.client.GroupMembershipClient;
import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.dto.CreateExpenseAdjustmentRequest;
import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseAdjustmentResponse;
import com.circleup.expense_service.dto.ExpenseAdjustmentShareRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.dto.SettlementSuggestionResponse;
import com.circleup.expense_service.repository.ExpenseRepository;
import com.circleup.expense_service.repository.SettlementRepository;
import com.circleup.expense_service.service.BalanceService;
import com.circleup.expense_service.service.ExpenseService;
import com.circleup.expense_service.service.SettlementService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class ExpenseCorrectionAndCancellationIntegrationTest {

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private SettlementService settlementService;

    @Autowired
    private BalanceService balanceService;

    @Autowired
    private ExpenseRepository expenseRepository;

    @Autowired
    private SettlementRepository settlementRepository;

    @MockitoBean
    private GroupMembershipClient groupMembershipClient;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldPersistAdjustmentsAndCancellationsAndRecalculateBalances() {
        String groupId = "test-group-" + UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("user-A", "n/a", "ROLE_USER")
        );

        // 1. Create an expense of 10000 split equally between user-A and user-B.
        CreateExpenseRequest createExpense = new CreateExpenseRequest();
        createExpense.setPayerUserId("user-A");
        createExpense.setDescription("Team lunch");
        createExpense.setAmountMinor(10000L);
        createExpense.setCurrency("INR");
        createExpense.setSplitType("EQUAL");
        createExpense.setShares(List.of(
                shareRequest("user-A"),
                shareRequest("user-B")
        ));

        ExpenseResponse createdExpense =
                expenseService.createExpense(groupId, createExpense, UUID.randomUUID().toString());
        assertEquals(10000L, createdExpense.getEffectiveAmountMinor());

        // 2. Add a +2000 adjustment (user-A +500, user-B +1500).
        CreateExpenseAdjustmentRequest adjustmentRequest = new CreateExpenseAdjustmentRequest();
        adjustmentRequest.setReason("Added service charge");
        adjustmentRequest.setCreatedBy("user-A");
        adjustmentRequest.setAmountDeltaMinor(2000L);
        adjustmentRequest.setShares(List.of(
                adjustmentShare("user-A", 500L),
                adjustmentShare("user-B", 1500L)
        ));

        ExpenseAdjustmentResponse adjustment =
                expenseService.createAdjustment(createdExpense.getId(), adjustmentRequest);
        assertNotNull(adjustment.getCreatedAt());

        ExpenseResponse updatedExpense = expenseService.getExpenseById(createdExpense.getId());
        assertEquals(10000L, updatedExpense.getAmountMinor());
        assertEquals(12000L, updatedExpense.getEffectiveAmountMinor());

        List<ExpenseAdjustmentResponse> adjustments =
                expenseService.getAdjustmentsByExpense(createdExpense.getId());
        assertEquals(1, adjustments.size());
        assertEquals(2, adjustments.get(0).getShares().size());

        // Check updated balances and settlement suggestions.
        Map<String, Long> balancesAfterAdjustment = toBalanceMap(
                balanceService.calculateGroupBalances(groupId)
        );
        assertEquals(6500L, balancesAfterAdjustment.get("user-A"));
        assertEquals(-6500L, balancesAfterAdjustment.get("user-B"));

        List<SettlementSuggestionResponse> suggestionsAfterAdjustment =
                balanceService.simplifyGroupDebts(groupId);
        assertEquals(1, suggestionsAfterAdjustment.size());
        assertEquals(6500L, suggestionsAfterAdjustment.get(0).amountMinor());

        // 3. Record a partial settlement of 2500, then cancel it.
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("user-B", "n/a", "ROLE_USER")
        );
        SettlementRequest settlementRequest = new SettlementRequest();
        settlementRequest.setFromUserId("user-B");
        settlementRequest.setToUserId("user-A");
        settlementRequest.setAmountMinor(2500L);
        settlementRequest.setCurrency("INR");

        SettlementResponse settlement =
                settlementService.createSettlement(groupId, settlementRequest, UUID.randomUUID().toString());

        Map<String, Long> balancesAfterSettlement = toBalanceMap(
                balanceService.calculateGroupBalances(groupId)
        );
        assertEquals(4000L, balancesAfterSettlement.get("user-A"));
        assertEquals(-4000L, balancesAfterSettlement.get("user-B"));

        SettlementResponse cancelledSettlement =
                settlementService.cancelSettlement(settlement.getId());
        assertEquals("CANCELLED", cancelledSettlement.getStatus());
        assertTrue(settlementRepository.findById(settlement.getId()).isPresent());

        assertThrows(
                IllegalStateException.class,
                () -> settlementService.cancelSettlement(settlement.getId())
        );

        Map<String, Long> balancesAfterSettlementCancel = toBalanceMap(
                balanceService.calculateGroupBalances(groupId)
        );
        assertEquals(6500L, balancesAfterSettlementCancel.get("user-A"));
        assertEquals(-6500L, balancesAfterSettlementCancel.get("user-B"));

        // 4. Cancel the expense; balances and suggestions return to zero while history remains.
        ExpenseResponse cancelledExpense =
                expenseService.cancelExpense(createdExpense.getId());
        assertEquals("CANCELLED", cancelledExpense.getStatus());
        assertTrue(expenseRepository.findById(createdExpense.getId()).isPresent());

        assertThrows(
                IllegalStateException.class,
                () -> expenseService.cancelExpense(createdExpense.getId())
        );

        assertTrue(balanceService.calculateGroupBalances(groupId).isEmpty());
        assertTrue(balanceService.simplifyGroupDebts(groupId).isEmpty());
    }

    private ExpenseShareRequest shareRequest(String userId) {
        ExpenseShareRequest share = new ExpenseShareRequest();
        share.setUserId(userId);
        return share;
    }

    private ExpenseAdjustmentShareRequest adjustmentShare(String userId, long delta) {
        ExpenseAdjustmentShareRequest share = new ExpenseAdjustmentShareRequest();
        share.setUserId(userId);
        share.setShareDeltaMinor(delta);
        return share;
    }

    private Map<String, Long> toBalanceMap(List<BalanceResponse> balances) {
        return balances.stream()
                .collect(Collectors.toMap(
                        BalanceResponse::getUserId,
                        BalanceResponse::getNetBalanceMinor
                ));
    }
}
