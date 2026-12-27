package com.circleup.expense_service.integration;

import com.circleup.expense_service.client.GroupMembershipClient;
import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.entity.Expense;
import com.circleup.expense_service.entity.IdempotencyRecord;
import com.circleup.expense_service.entity.Settlement;
import com.circleup.expense_service.exception.IdempotencyConflictException;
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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class IdempotencyIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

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
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private GroupMembershipClient groupMembershipClient;

    private final Set<String> createdGroups = new HashSet<>();

    @AfterEach
    void cleanup() {
        for (String groupId : createdGroups) {
            List<Expense> expenses = expenseRepository.findByGroupIdOrderByCreatedAtDesc(groupId);
            for (Expense expense : expenses) {
                UUID expenseId = expense.getId();
                outboxEventRepository.deleteAll(
                        outboxEventRepository.findAll().stream()
                                .filter(e -> expenseId.equals(e.getAggregateId()))
                                .toList()
                );
                auditLogRepository.deleteAll(auditLogRepository.findByTargetIdOrderByCreatedAtDesc(expenseId));
                participantRepository.deleteAll(participantRepository.findByExpenseId(expenseId));
                shareRepository.deleteAll(shareRepository.findByExpenseId(expenseId));
                expenseRepository.deleteById(expenseId);
            }

            List<Settlement> settlements = settlementRepository.findByGroupIdOrderByCreatedAtDesc(groupId);
            for (Settlement settlement : settlements) {
                UUID settlementId = settlement.getId();
                outboxEventRepository.deleteAll(
                        outboxEventRepository.findAll().stream()
                                .filter(e -> settlementId.equals(e.getAggregateId()))
                                .toList()
                );
                auditLogRepository.deleteAll(auditLogRepository.findByTargetIdOrderByCreatedAtDesc(settlementId));
                settlementRepository.deleteById(settlementId);
            }

            String expenseScope = IdempotencyService.expenseScope(groupId);
            String settlementScope = IdempotencyService.settlementScope(groupId);
            idempotencyRecordRepository.deleteAll(
                    idempotencyRecordRepository.findAll().stream()
                            .filter(r -> expenseScope.equals(r.getEndpoint())
                                    || settlementScope.equals(r.getEndpoint()))
                            .toList()
            );
        }
        createdGroups.clear();
    }

    @Test
    void shouldReplayExpenseWithSameKeyAndRejectDifferentPayloadWithConflict() throws Exception {
        String groupId = newGroupId();
        String key = "exp-replay-" + UUID.randomUUID();

        String payloadOne = """
                {
                  "payerUserId": "user-1",
                  "description": "Electricity Bill",
                  "amountMinor": 3000,
                  "currency": "INR",
                  "splitType": "EQUAL",
                  "shares": [
                    { "userId": "user-1" },
                    { "userId": "user-2" }
                  ]
                }
                """;

        // Same business payload with reordered JSON keys and whitespace/case variations.
        String payloadSameSemanticDifferentOrder = """
                {
                  "shares": [
                    { "userId": " user-1 " },
                    { "userId": "user-2" }
                  ],
                  "splitType": "equal",
                  "currency": "inr",
                  "amountMinor": 3000,
                  "description": " Electricity Bill ",
                  "payerUserId": " user-1 "
                }
                """;

        MvcResult firstResult = mockMvc.perform(post("/api/v1/groups/{groupId}/expenses", groupId)
                        .with(jwt().jwt(jwt -> jwt.subject("user-1")))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadOne))
                .andExpect(status().isCreated())
                .andReturn();

        MvcResult replayResult = mockMvc.perform(post("/api/v1/groups/{groupId}/expenses", " " + groupId + " ")
                        .with(jwt().jwt(jwt -> jwt.subject("user-1")))
                        .header("Idempotency-Key", " " + key + " ")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadSameSemanticDifferentOrder))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode firstJson = objectMapper.readTree(firstResult.getResponse().getContentAsString());
        JsonNode replayJson = objectMapper.readTree(replayResult.getResponse().getContentAsString());

        assertEquals(firstJson.get("id").asText(), replayJson.get("id").asText());
        assertEquals(firstJson, replayJson);

        List<Expense> savedExpenses = expenseRepository.findByGroupIdOrderByCreatedAtDesc(groupId);
        assertEquals(1, savedExpenses.size());

        UUID expenseId = savedExpenses.get(0).getId();
        assertEquals(1, auditLogRepository.findByTargetIdOrderByCreatedAtDesc(expenseId).size());
        assertEquals(1, outboxEventRepository.findAll().stream()
                .filter(e -> expenseId.equals(e.getAggregateId()))
                .count());

        // Different payload with same key must return 409 Conflict and create no new record.
        String differentPayload = """
                {
                  "payerUserId": "user-1",
                  "description": "Water Bill",
                  "amountMinor": 4500,
                  "currency": "INR",
                  "splitType": "EQUAL",
                  "shares": [
                    { "userId": "user-1" },
                    { "userId": "user-2" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/expenses", groupId)
                        .with(jwt().jwt(jwt -> jwt.subject("user-1")))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(differentPayload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));

        assertEquals(1, expenseRepository.findByGroupIdOrderByCreatedAtDesc(groupId).size());
    }

    @Test
    void shouldReplaySettlementHonoringPersistedStatusAndAllowSameKeyAcrossGroupsAndOperations() throws Exception {
        String groupOne = newGroupId();
        String groupTwo = newGroupId();
        String sharedKey = "shared-key-" + UUID.randomUUID();

        // Seed active expenses so user-2 owes user-1 1200 INR in both groups.
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("user-1", "n/a", "ROLE_USER")
        );
        try {
            expenseService.createExpense(groupOne, buildExpenseRequest("Seed G1", 2400L), "seed-g1-" + UUID.randomUUID());
            expenseService.createExpense(groupTwo, buildExpenseRequest("Seed G2", 2400L), "seed-g2-" + UUID.randomUUID());
        } finally {
            SecurityContextHolder.clearContext();
        }

        String settlementPayload = """
                {
                  "fromUserId": "user-2",
                  "toUserId": "user-1",
                  "amountMinor": 1200,
                  "currency": "INR"
                }
                """;

        // 1. Settlement in groupOne
        MvcResult firstSettlement = mockMvc.perform(post("/api/v1/groups/{groupId}/settlements", groupOne)
                        .with(jwt().jwt(jwt -> jwt.subject("user-2")))
                        .header("Idempotency-Key", sharedKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(settlementPayload))
                .andExpect(status().isCreated())
                .andReturn();

        // Update persisted status in DB to 202 to verify replay reads persisted response_status instead of hardcoding 201.
        IdempotencyRecord storedRecord = idempotencyRecordRepository
                .findByIdempotencyKeyAndEndpoint(sharedKey, IdempotencyService.settlementScope(groupOne))
                .orElseThrow();
        storedRecord.setResponseStatus(202);
        idempotencyRecordRepository.save(storedRecord);

        MvcResult replayedSettlement = mockMvc.perform(post("/api/v1/groups/{groupId}/settlements", groupOne)
                        .with(jwt().jwt(jwt -> jwt.subject("user-2")))
                        .header("Idempotency-Key", sharedKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(settlementPayload))
                .andExpect(status().isAccepted())
                .andReturn();

        assertEquals(
                objectMapper.readTree(firstSettlement.getResponse().getContentAsString()),
                objectMapper.readTree(replayedSettlement.getResponse().getContentAsString())
        );
        assertEquals(1, settlementRepository.findByGroupIdOrderByCreatedAtDesc(groupOne).size());

        // 2. Same key for a settlement in a DIFFERENT group (groupTwo) must work independently.
        mockMvc.perform(post("/api/v1/groups/{groupId}/settlements", groupTwo)
                        .with(jwt().jwt(jwt -> jwt.subject("user-2")))
                        .header("Idempotency-Key", sharedKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(settlementPayload))
                .andExpect(status().isCreated());
        assertEquals(1, settlementRepository.findByGroupIdOrderByCreatedAtDesc(groupTwo).size());

        // 3. Same key for an EXPENSE in the SAME group (groupOne) must work independently.
        String expensePayload = """
                {
                  "payerUserId": "user-1",
                  "description": "Cab",
                  "amountMinor": 1200,
                  "currency": "INR",
                  "splitType": "EQUAL",
                  "shares": [
                    { "userId": "user-1" },
                    { "userId": "user-2" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/expenses", groupOne)
                        .with(jwt().jwt(jwt -> jwt.subject("user-1")))
                        .header("Idempotency-Key", sharedKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(expensePayload))
                .andExpect(status().isCreated());
        assertEquals(2, expenseRepository.findByGroupIdOrderByCreatedAtDesc(groupOne).size());

        // 4. Different settlement payload in groupOne with same key must conflict.
        String conflictingSettlement = """
                {
                  "fromUserId": "user-2",
                  "toUserId": "user-1",
                  "amountMinor": 9999,
                  "currency": "INR"
                }
                """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/settlements", groupOne)
                        .with(jwt().jwt(jwt -> jwt.subject("user-2")))
                        .header("Idempotency-Key", sharedKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(conflictingSettlement))
                .andExpect(status().isConflict());
    }

    @Test
    void shouldHandleConcurrentIdenticalRequestsSafelyWithPostgreSqlAdvisoryLock() throws Exception {
        String groupId = newGroupId();
        String key = "concurrent-exp-" + UUID.randomUUID();
        int threadCount = 5;

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        List<Future<ExpenseResponse>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threadCount; i++) {
                Callable<ExpenseResponse> task = () -> {
                    CreateExpenseRequest request = buildExpenseRequest("Concurrent dinner", 5000L);
                    readyLatch.countDown();
                    assertTrue(startLatch.await(5, TimeUnit.SECONDS));
                    SecurityContextHolder.getContext().setAuthentication(
                            new TestingAuthenticationToken("user-1", "n/a", "ROLE_USER")
                    );
                    try {
                        return expenseService.createExpense(groupId, request, key);
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                };
                futures.add(executor.submit(task));
            }

            assertTrue(readyLatch.await(5, TimeUnit.SECONDS));
            startLatch.countDown();

            Set<UUID> returnedIds = new HashSet<>();
            for (Future<ExpenseResponse> future : futures) {
                returnedIds.add(future.get(15, TimeUnit.SECONDS).getId());
            }

            assertEquals(1, returnedIds.size());
            assertEquals(1, expenseRepository.findByGroupIdOrderByCreatedAtDesc(groupId).size());

            UUID onlyExpenseId = returnedIds.iterator().next();
            assertEquals(1, auditLogRepository.findByTargetIdOrderByCreatedAtDesc(onlyExpenseId).size());
            assertEquals(1, outboxEventRepository.findAll().stream()
                    .filter(e -> onlyExpenseId.equals(e.getAggregateId()))
                    .count());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldDetectConcurrentConflictWhenPayloadsDifferUnderSameKey() throws Exception {
        String groupId = newGroupId();
        String key = "concurrent-conflict-" + UUID.randomUUID();

        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("user-1", "n/a", "ROLE_USER")
        );
        try {
            expenseService.createExpense(groupId, buildExpenseRequest("Seed Debt", 4000L), "seed-" + UUID.randomUUID());
        } finally {
            SecurityContextHolder.clearContext();
        }

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);

        try {
            Future<Object> f1 = executor.submit(() -> {
                SettlementRequest req = buildSettlementRequest(1000L);
                readyLatch.countDown();
                assertTrue(startLatch.await(5, TimeUnit.SECONDS));
                SecurityContextHolder.getContext().setAuthentication(
                        new TestingAuthenticationToken("user-2", "n/a", "ROLE_USER")
                );
                try {
                    return settlementService.createSettlement(groupId, req, key);
                } catch (IdempotencyConflictException ex) {
                    return ex;
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });

            Future<Object> f2 = executor.submit(() -> {
                SettlementRequest req = buildSettlementRequest(2000L);
                readyLatch.countDown();
                assertTrue(startLatch.await(5, TimeUnit.SECONDS));
                SecurityContextHolder.getContext().setAuthentication(
                        new TestingAuthenticationToken("user-2", "n/a", "ROLE_USER")
                );
                try {
                    return settlementService.createSettlement(groupId, req, key);
                } catch (IdempotencyConflictException ex) {
                    return ex;
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });

            assertTrue(readyLatch.await(5, TimeUnit.SECONDS));
            startLatch.countDown();

            Object r1 = f1.get(15, TimeUnit.SECONDS);
            Object r2 = f2.get(15, TimeUnit.SECONDS);

            boolean oneSuccessOneConflict =
                    (r1 instanceof SettlementResponse && r2 instanceof IdempotencyConflictException)
                            || (r2 instanceof SettlementResponse && r1 instanceof IdempotencyConflictException);

            assertTrue(oneSuccessOneConflict, "Expected one success and one IdempotencyConflictException");
            assertEquals(1, settlementRepository.findByGroupIdOrderByCreatedAtDesc(groupId).size());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldPreventConcurrentOverSettlementAcrossDistinctIdempotencyKeys() throws Exception {
        String groupId = newGroupId();

        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("user-1", "n/a", "ROLE_USER")
        );
        try {
            // user-2 owes user-1 2000 INR.
            expenseService.createExpense(groupId, buildExpenseRequest("Shared rent", 4000L), "seed-" + UUID.randomUUID());
        } finally {
            SecurityContextHolder.clearContext();
        }

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);

        try {
            Future<Object> f1 = executor.submit(() -> {
                SettlementRequest req = buildSettlementRequest(1500L);
                readyLatch.countDown();
                assertTrue(startLatch.await(5, TimeUnit.SECONDS));
                SecurityContextHolder.getContext().setAuthentication(
                        new TestingAuthenticationToken("user-2", "n/a", "ROLE_USER")
                );
                try {
                    return settlementService.createSettlement(groupId, req, "race-key-1-" + UUID.randomUUID());
                } catch (RuntimeException ex) {
                    return ex;
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });

            Future<Object> f2 = executor.submit(() -> {
                SettlementRequest req = buildSettlementRequest(1600L);
                readyLatch.countDown();
                assertTrue(startLatch.await(5, TimeUnit.SECONDS));
                SecurityContextHolder.getContext().setAuthentication(
                        new TestingAuthenticationToken("user-2", "n/a", "ROLE_USER")
                );
                try {
                    return settlementService.createSettlement(groupId, req, "race-key-2-" + UUID.randomUUID());
                } catch (RuntimeException ex) {
                    return ex;
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });

            assertTrue(readyLatch.await(5, TimeUnit.SECONDS));
            startLatch.countDown();

            Object r1 = f1.get(15, TimeUnit.SECONDS);
            Object r2 = f2.get(15, TimeUnit.SECONDS);

            boolean oneSuccessOneRejected =
                    (r1 instanceof SettlementResponse && r2 instanceof IllegalArgumentException)
                            || (r2 instanceof SettlementResponse && r1 instanceof IllegalArgumentException);

            assertTrue(oneSuccessOneRejected, "Expected one success and one IllegalArgumentException for over-settlement");
            assertEquals(1, settlementRepository.findByGroupIdOrderByCreatedAtDesc(groupId).size());
        } finally {
            executor.shutdownNow();
        }
    }

    private String newGroupId() {
        String groupId = "idem-int-" + UUID.randomUUID();
        createdGroups.add(groupId);
        return groupId;
    }

    private CreateExpenseRequest buildExpenseRequest(String description, long amountMinor) {
        CreateExpenseRequest request = new CreateExpenseRequest();
        request.setPayerUserId("user-1");
        request.setDescription(description);
        request.setAmountMinor(amountMinor);
        request.setCurrency("INR");
        request.setSplitType("EQUAL");

        ExpenseShareRequest s1 = new ExpenseShareRequest();
        s1.setUserId("user-1");
        ExpenseShareRequest s2 = new ExpenseShareRequest();
        s2.setUserId("user-2");
        request.setShares(List.of(s1, s2));
        return request;
    }

    private SettlementRequest buildSettlementRequest(long amountMinor) {
        SettlementRequest request = new SettlementRequest();
        request.setFromUserId("user-2");
        request.setToUserId("user-1");
        request.setAmountMinor(amountMinor);
        request.setCurrency("INR");
        return request;
    }
}
