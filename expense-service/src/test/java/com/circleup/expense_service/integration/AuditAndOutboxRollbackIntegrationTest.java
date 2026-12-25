package com.circleup.expense_service.integration;

import com.circleup.expense_service.client.GroupMembershipClient;
import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.entity.OutboxEvent;
import com.circleup.expense_service.repository.ExpenseAuditLogRepository;
import com.circleup.expense_service.repository.ExpenseParticipantRepository;
import com.circleup.expense_service.repository.ExpenseRepository;
import com.circleup.expense_service.repository.ExpenseShareRepository;
import com.circleup.expense_service.repository.IdempotencyRecordRepository;
import com.circleup.expense_service.repository.OutboxEventRepository;
import com.circleup.expense_service.repository.SettlementRepository;
import com.circleup.expense_service.service.ExpenseService;
import com.circleup.expense_service.service.IdempotencyService;
import com.circleup.expense_service.service.SettlementService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

@SpringBootTest
class AuditAndOutboxRollbackIntegrationTest {

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private SettlementService settlementService;

    @Autowired
    private ExpenseRepository expenseRepository;

    @Autowired
    private ExpenseShareRepository shareRepository;

    @Autowired
    private ExpenseParticipantRepository participantRepository;

    @Autowired
    private SettlementRepository settlementRepository;

    @Autowired
    private ExpenseAuditLogRepository auditLogRepository;

    @Autowired
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @MockitoSpyBean
    private OutboxEventRepository outboxEventRepository;

    @MockitoBean
    private GroupMembershipClient groupMembershipClient;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldRollBackExpenseAndAuditLogWhenOutboxSaveFails() {
        String groupId = "rollback-group-" + UUID.randomUUID();
        String actorId = "rollback-user-" + UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(actorId, "n/a", "ROLE_USER")
        );

        CreateExpenseRequest request = new CreateExpenseRequest();
        request.setPayerUserId(actorId);
        request.setDescription("Rollback test expense");
        request.setAmountMinor(4000L);
        request.setCurrency("INR");
        request.setSplitType("EQUAL");

        ExpenseShareRequest s1 = new ExpenseShareRequest();
        s1.setUserId(actorId);
        ExpenseShareRequest s2 = new ExpenseShareRequest();
        s2.setUserId("other-user");
        request.setShares(List.of(s1, s2));

        String idempotencyKey = "rollback-exp-" + UUID.randomUUID();
        doThrow(new RuntimeException("Simulated outbox failure"))
                .when(outboxEventRepository)
                .save(any(OutboxEvent.class));

        assertThrows(
                RuntimeException.class,
                () -> expenseService.createExpense(groupId, request, idempotencyKey)
        );

        assertTrue(expenseRepository.findByGroupIdOrderByCreatedAtDesc(groupId).isEmpty());
        assertTrue(auditLogRepository.findByActorUserId(actorId).isEmpty());
        assertTrue(idempotencyRecordRepository
                .findByIdempotencyKeyAndEndpoint(idempotencyKey, IdempotencyService.expenseScope(groupId))
                .isEmpty());
        assertTrue(outboxEventRepository.findByPublishedAtIsNullOrderByCreatedAtAsc().stream()
                .noneMatch(e -> e.getPayload().contains(groupId)));
    }

    @Test
    void shouldRollBackSettlementAndAuditLogWhenOutboxSaveFails() {
        String groupId = "rollback-settlement-group-" + UUID.randomUUID();
        String actorId = "rollback-sender-" + UUID.randomUUID();
        String setupKey = "setup-exp-" + UUID.randomUUID();

        // Seed an active expense so actorId legitimately owes receiver-user 1500 INR.
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("receiver-user", "n/a", "ROLE_USER")
        );
        CreateExpenseRequest expenseRequest = new CreateExpenseRequest();
        expenseRequest.setPayerUserId("receiver-user");
        expenseRequest.setDescription("Shared meal");
        expenseRequest.setAmountMinor(3000L);
        expenseRequest.setCurrency("INR");
        expenseRequest.setSplitType("EQUAL");
        ExpenseShareRequest es1 = new ExpenseShareRequest();
        es1.setUserId("receiver-user");
        ExpenseShareRequest es2 = new ExpenseShareRequest();
        es2.setUserId(actorId);
        expenseRequest.setShares(List.of(es1, es2));

        ExpenseResponse setupExpense = expenseService.createExpense(groupId, expenseRequest, setupKey);
        UUID setupExpenseId = setupExpense.getId();

        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(actorId, "n/a", "ROLE_USER")
        );

        SettlementRequest request = new SettlementRequest();
        request.setFromUserId(actorId);
        request.setToUserId("receiver-user");
        request.setAmountMinor(1500L);
        request.setCurrency("INR");

        String idempotencyKey = "rollback-settle-" + UUID.randomUUID();
        try {
            doThrow(new RuntimeException("Simulated outbox failure"))
                    .when(outboxEventRepository)
                    .save(any(OutboxEvent.class));

            assertThrows(
                    RuntimeException.class,
                    () -> settlementService.createSettlement(groupId, request, idempotencyKey)
            );

            assertTrue(settlementRepository.findByGroupIdOrderByCreatedAtDesc(groupId).isEmpty());
            assertTrue(auditLogRepository.findByActorUserId(actorId).isEmpty());
            assertTrue(idempotencyRecordRepository
                    .findByIdempotencyKeyAndEndpoint(idempotencyKey, IdempotencyService.settlementScope(groupId))
                    .isEmpty());
            assertTrue(outboxEventRepository.findByPublishedAtIsNullOrderByCreatedAtAsc().stream()
                    .noneMatch(e -> e.getPayload().contains("SETTLEMENT_RECORDED") && e.getPayload().contains(groupId)));
        } finally {
            reset(outboxEventRepository);
            outboxEventRepository.deleteAll(
                    outboxEventRepository.findAll().stream()
                            .filter(e -> setupExpenseId.equals(e.getAggregateId()))
                            .toList()
            );
            auditLogRepository.deleteAll(auditLogRepository.findByTargetIdOrderByCreatedAtDesc(setupExpenseId));
            participantRepository.deleteAll(participantRepository.findByExpenseId(setupExpenseId));
            shareRepository.deleteAll(shareRepository.findByExpenseId(setupExpenseId));
            idempotencyRecordRepository
                    .findByIdempotencyKeyAndEndpoint(setupKey, IdempotencyService.expenseScope(groupId))
                    .ifPresent(idempotencyRecordRepository::delete);
            expenseRepository.deleteById(setupExpenseId);
        }
    }

    @Test
    void shouldAllowRetryWithSameIdempotencyKeyAfterTransactionRollback() {
        String groupId = "rollback-retry-group-" + UUID.randomUUID();
        String actorId = "rollback-retry-user-" + UUID.randomUUID();
        String idempotencyKey = "rollback-retry-key-" + UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(actorId, "n/a", "ROLE_USER")
        );

        CreateExpenseRequest request = new CreateExpenseRequest();
        request.setPayerUserId(actorId);
        request.setDescription("Retry after rollback");
        request.setAmountMinor(4000L);
        request.setCurrency("INR");
        request.setSplitType("EQUAL");

        ExpenseShareRequest s1 = new ExpenseShareRequest();
        s1.setUserId(actorId);
        ExpenseShareRequest s2 = new ExpenseShareRequest();
        s2.setUserId("other-user");
        request.setShares(List.of(s1, s2));

        UUID createdExpenseId = null;
        try {
            doThrow(new RuntimeException("Simulated transient outbox failure"))
                    .when(outboxEventRepository)
                    .save(any(OutboxEvent.class));

            assertThrows(
                    RuntimeException.class,
                    () -> expenseService.createExpense(groupId, request, idempotencyKey)
            );

            assertTrue(expenseRepository.findByGroupIdOrderByCreatedAtDesc(groupId).isEmpty());
            assertTrue(auditLogRepository.findByActorUserId(actorId).isEmpty());
            assertTrue(idempotencyRecordRepository
                    .findByIdempotencyKeyAndEndpoint(idempotencyKey, IdempotencyService.expenseScope(groupId))
                    .isEmpty());

            // Restore real spy behavior and retry with the exact same Idempotency-Key.
            reset(outboxEventRepository);
            ExpenseResponse retried = expenseService.createExpense(groupId, request, idempotencyKey);
            createdExpenseId = retried.getId();

            assertNotNull(createdExpenseId);
            assertEquals(1, expenseRepository.findByGroupIdOrderByCreatedAtDesc(groupId).size());
            assertEquals(1, auditLogRepository.findByActorUserId(actorId).size());
            assertTrue(idempotencyRecordRepository
                    .findByIdempotencyKeyAndEndpoint(idempotencyKey, IdempotencyService.expenseScope(groupId))
                    .isPresent());
        } finally {
            reset(outboxEventRepository);
            if (createdExpenseId != null) {
                UUID expenseId = createdExpenseId;
                outboxEventRepository.deleteAll(
                        outboxEventRepository.findAll().stream()
                                .filter(e -> expenseId.equals(e.getAggregateId()))
                                .toList()
                );
                auditLogRepository.deleteAll(auditLogRepository.findByTargetIdOrderByCreatedAtDesc(expenseId));
                participantRepository.deleteAll(participantRepository.findByExpenseId(expenseId));
                shareRepository.deleteAll(shareRepository.findByExpenseId(expenseId));
                idempotencyRecordRepository
                        .findByIdempotencyKeyAndEndpoint(idempotencyKey, IdempotencyService.expenseScope(groupId))
                        .ifPresent(idempotencyRecordRepository::delete);
                expenseRepository.deleteById(expenseId);
            }
        }
    }
}
