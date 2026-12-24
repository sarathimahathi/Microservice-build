package com.circleup.expense_service.integration;

import com.circleup.expense_service.client.GroupMembershipClient;
import com.circleup.expense_service.dto.CreateExpenseAdjustmentRequest;
import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseAdjustmentShareRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.entity.IdempotencyRecord;
import com.circleup.expense_service.entity.OutboxEvent;
import com.circleup.expense_service.repository.ExpenseAdjustmentRepository;
import com.circleup.expense_service.repository.ExpenseAdjustmentShareRepository;
import com.circleup.expense_service.repository.ExpenseAuditLogRepository;
import com.circleup.expense_service.repository.ExpenseParticipantRepository;
import com.circleup.expense_service.repository.ExpenseRepository;
import com.circleup.expense_service.repository.ExpenseShareRepository;
import com.circleup.expense_service.repository.IdempotencyRecordRepository;
import com.circleup.expense_service.repository.OutboxEventRepository;
import com.circleup.expense_service.service.BalanceService;
import com.circleup.expense_service.service.ExpenseService;
import com.circleup.expense_service.service.IdempotencyCleanupService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.jpa.properties.hibernate.generate_statistics=true"
})
class MaintenanceAndPerformanceIntegrationTest {

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private BalanceService balanceService;

    @Autowired
    private IdempotencyCleanupService idempotencyCleanupService;

    @Autowired
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ExpenseRepository expenseRepository;

    @Autowired
    private ExpenseShareRepository shareRepository;

    @Autowired
    private ExpenseParticipantRepository participantRepository;

    @Autowired
    private ExpenseAdjustmentRepository adjustmentRepository;

    @Autowired
    private ExpenseAdjustmentShareRepository adjustmentShareRepository;

    @Autowired
    private ExpenseAuditLogRepository auditLogRepository;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private GroupMembershipClient groupMembershipClient;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldPurgeOnlyExpiredIdempotencyRecordsAndLeaveOutboxUntouched() {
        String expiredKey = "expired-cleanup-" + UUID.randomUUID();
        String freshKey = "fresh-cleanup-" + UUID.randomUUID();
        String scope = "CREATE_EXPENSE:cleanup-group";

        IdempotencyRecord expired = new IdempotencyRecord();
        expired.setIdempotencyKey(expiredKey);
        expired.setEndpoint(scope);
        expired.setRequestHash("a".repeat(64));
        expired.setResponseStatus(201);
        expired.setResponseBody("{}");
        IdempotencyRecord savedExpired = idempotencyRecordRepository.saveAndFlush(expired);

        jdbcTemplate.update(
                "UPDATE idempotency_keys SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.now().minus(200, ChronoUnit.HOURS)),
                savedExpired.getId()
        );

        IdempotencyRecord fresh = new IdempotencyRecord();
        fresh.setIdempotencyKey(freshKey);
        fresh.setEndpoint(scope);
        fresh.setRequestHash("b".repeat(64));
        fresh.setResponseStatus(201);
        fresh.setResponseBody("{}");
        IdempotencyRecord savedFresh = idempotencyRecordRepository.saveAndFlush(fresh);

        OutboxEvent unpublishedOutbox = new OutboxEvent();
        unpublishedOutbox.setEventType("EXPENSE_CREATED");
        unpublishedOutbox.setAggregateId(UUID.randomUUID());
        unpublishedOutbox.setSchemaVersion(1);
        unpublishedOutbox.setPayload("{\"test\":true}");
        OutboxEvent savedOutbox = outboxEventRepository.saveAndFlush(unpublishedOutbox);

        try {
            int deleted = idempotencyCleanupService.purgeExpiredBefore(Instant.now().minus(24, ChronoUnit.HOURS));
            assertTrue(deleted >= 1);
            assertTrue(idempotencyRecordRepository.findById(savedExpired.getId()).isEmpty());
            assertTrue(idempotencyRecordRepository.findById(savedFresh.getId()).isPresent());
            assertTrue(outboxEventRepository.findById(savedOutbox.getId()).isPresent());
        } finally {
            idempotencyRecordRepository.findById(savedExpired.getId()).ifPresent(idempotencyRecordRepository::delete);
            idempotencyRecordRepository.findById(savedFresh.getId()).ifPresent(idempotencyRecordRepository::delete);
            outboxEventRepository.findById(savedOutbox.getId()).ifPresent(outboxEventRepository::delete);
        }
    }

    @Test
    void shouldCalculateBalancesWithoutNPlusOneQueries() {
        String groupId = "perf-group-" + UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("user-A", "n/a", "ROLE_USER")
        );

        for (int i = 0; i < 6; i++) {
            CreateExpenseRequest expenseRequest = new CreateExpenseRequest();
            expenseRequest.setPayerUserId("user-A");
            expenseRequest.setDescription("Expense #" + i);
            expenseRequest.setAmountMinor(2000L);
            expenseRequest.setCurrency("INR");
            expenseRequest.setSplitType("EQUAL");
            expenseRequest.setShares(List.of(share("user-A"), share("user-B")));

            ExpenseResponse created = expenseService.createExpense(
                    groupId,
                    expenseRequest,
                    "perf-exp-" + i + "-" + UUID.randomUUID()
            );

            CreateExpenseAdjustmentRequest adj = new CreateExpenseAdjustmentRequest();
            adj.setReason("Tip #" + i);
            adj.setCreatedBy("user-A");
            adj.setAmountDeltaMinor(200L);
            adj.setShares(List.of(adjShare("user-A", 100L), adjShare("user-B", 100L)));
            expenseService.createAdjustment(created.getId(), adj);
        }

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();

        try {
            var balances = balanceService.calculateGroupBalances(groupId);
            long queryCount = stats.getPrepareStatementCount();

            assertEquals(2, balances.size());
            // Constant batched queries: active expenses + shares IN + adjustments IN + adjustmentShares IN + settlements = 5.
            assertTrue(queryCount <= 5, "Expected <= 5 queries without N+1, got " + queryCount);

            stats.clear();
            var expenses = expenseService.getExpensesByGroup(groupId);
            long listQueryCount = stats.getPrepareStatementCount();
            assertEquals(6, expenses.size());
            assertTrue(listQueryCount <= 2, "Expected <= 2 queries for listing expenses, got " + listQueryCount);
        } finally {
            List<com.circleup.expense_service.entity.Expense> createdExpenses =
                    expenseRepository.findByGroupIdOrderByCreatedAtDesc(groupId);
            for (var e : createdExpenses) {
                UUID eid = e.getId();
                var adjs = adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(eid);
                for (var a : adjs) {
                    adjustmentShareRepository.deleteAll(adjustmentShareRepository.findByAdjustmentId(a.getId()));
                }
                adjustmentRepository.deleteAll(adjs);
                participantRepository.deleteAll(participantRepository.findByExpenseId(eid));
                shareRepository.deleteAll(shareRepository.findByExpenseId(eid));
                auditLogRepository.deleteAll(auditLogRepository.findByTargetIdOrderByCreatedAtDesc(eid));
                outboxEventRepository.deleteAll(
                        outboxEventRepository.findAll().stream()
                                .filter(o -> eid.equals(o.getAggregateId()))
                                .toList()
                );
                expenseRepository.deleteById(eid);
            }
        }
    }

    private ExpenseShareRequest share(String userId) {
        ExpenseShareRequest s = new ExpenseShareRequest();
        s.setUserId(userId);
        return s;
    }

    private ExpenseAdjustmentShareRequest adjShare(String userId, long delta) {
        ExpenseAdjustmentShareRequest s = new ExpenseAdjustmentShareRequest();
        s.setUserId(userId);
        s.setShareDeltaMinor(delta);
        return s;
    }
}
