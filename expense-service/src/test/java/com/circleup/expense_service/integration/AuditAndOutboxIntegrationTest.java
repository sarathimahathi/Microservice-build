package com.circleup.expense_service.integration;

import com.circleup.expense_service.client.GroupMembershipClient;
import com.circleup.expense_service.dto.CreateExpenseAdjustmentRequest;
import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseAdjustmentShareRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.entity.ExpenseAuditLog;
import com.circleup.expense_service.entity.OutboxEvent;
import com.circleup.expense_service.repository.ExpenseAuditLogRepository;
import com.circleup.expense_service.repository.OutboxEventRepository;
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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class AuditAndOutboxIntegrationTest {

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private SettlementService settlementService;

    @Autowired
    private ExpenseAuditLogRepository auditLogRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @MockitoBean
    private GroupMembershipClient groupMembershipClient;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldPersistAuditLogsAndOutboxEventsForAllExpenseAndSettlementOperations() {
        String groupId = "audit-outbox-group-" + UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("user-A", "n/a", "ROLE_USER")
        );

        // 1. Expense creation
        CreateExpenseRequest createExpense = new CreateExpenseRequest();
        createExpense.setPayerUserId("user-A");
        createExpense.setDescription("Groceries");
        createExpense.setAmountMinor(10000L);
        createExpense.setCurrency("INR");
        createExpense.setSplitType("EQUAL");
        createExpense.setShares(List.of(shareRequest("user-A"), shareRequest("user-B")));

        ExpenseResponse expense = expenseService.createExpense(groupId, createExpense, UUID.randomUUID().toString());

        // 2. Expense adjustment
        CreateExpenseAdjustmentRequest adjustment = new CreateExpenseAdjustmentRequest();
        adjustment.setReason("Added delivery fee");
        adjustment.setCreatedBy("user-A");
        adjustment.setAmountDeltaMinor(1000L);
        adjustment.setShares(List.of(
                adjustmentShare("user-A", 500L),
                adjustmentShare("user-B", 500L)
        ));
        expenseService.createAdjustment(expense.getId(), adjustment);

        // 3. Settlement creation & cancellation while expense is still ACTIVE (user-B owes 5500 INR)
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("user-B", "n/a", "ROLE_USER")
        );
        SettlementRequest settlementRequest = new SettlementRequest();
        settlementRequest.setFromUserId("user-B");
        settlementRequest.setToUserId("user-A");
        settlementRequest.setAmountMinor(3000L);
        settlementRequest.setCurrency("INR");

        SettlementResponse settlement =
                settlementService.createSettlement(groupId, settlementRequest, UUID.randomUUID().toString());
        settlementService.cancelSettlement(settlement.getId());

        // 4. Expense cancellation
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("user-A", "n/a", "ROLE_USER")
        );
        expenseService.cancelExpense(expense.getId());

        List<ExpenseAuditLog> expenseAuditLogs =
                auditLogRepository.findByTargetIdOrderByCreatedAtDesc(expense.getId());
        assertEquals(3, expenseAuditLogs.size());
        assertTrue(expenseAuditLogs.stream().anyMatch(log -> "EXPENSE_CREATED".equals(log.getAction())));
        assertTrue(expenseAuditLogs.stream().anyMatch(log -> "EXPENSE_ADJUSTED".equals(log.getAction())));
        assertTrue(expenseAuditLogs.stream().anyMatch(log -> "EXPENSE_CANCELLED".equals(log.getAction())));

        List<OutboxEvent> unpublishedEvents =
                outboxEventRepository.findByPublishedAtIsNullOrderByCreatedAtAsc();
        List<OutboxEvent> expenseEvents = unpublishedEvents.stream()
                .filter(e -> expense.getId().equals(e.getAggregateId()))
                .toList();
        assertEquals(3, expenseEvents.size());
        assertEquals("EXPENSE_CREATED", expenseEvents.get(0).getEventType());
        assertEquals("EXPENSE_ADJUSTED", expenseEvents.get(1).getEventType());
        assertEquals("EXPENSE_CANCELLED", expenseEvents.get(2).getEventType());

        List<ExpenseAuditLog> settlementAuditLogs =
                auditLogRepository.findByTargetIdOrderByCreatedAtDesc(settlement.getId());
        assertEquals(2, settlementAuditLogs.size());
        assertTrue(settlementAuditLogs.stream().anyMatch(log -> "SETTLEMENT_RECORDED".equals(log.getAction())));
        assertTrue(settlementAuditLogs.stream().anyMatch(log -> "SETTLEMENT_CANCELLED".equals(log.getAction())));

        List<OutboxEvent> settlementEvents = outboxEventRepository
                .findByPublishedAtIsNullOrderByCreatedAtAsc()
                .stream()
                .filter(e -> settlement.getId().equals(e.getAggregateId()))
                .toList();
        assertEquals(2, settlementEvents.size());
        assertEquals("SETTLEMENT_RECORDED", settlementEvents.get(0).getEventType());
        assertEquals("SETTLEMENT_CANCELLED", settlementEvents.get(1).getEventType());
        assertTrue(settlementEvents.stream().allMatch(e -> e.getPublishedAt() == null));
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
}
