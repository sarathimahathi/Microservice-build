package com.circleup.expense_service.service;

import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.entity.IdempotencyRecord;
import com.circleup.expense_service.exception.IdempotencyConflictException;
import com.circleup.expense_service.repository.IdempotencyRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {

    @Mock
    private IdempotencyRecordRepository idempotencyRecordRepository;

    private ObjectMapper objectMapper;
    private IdempotencyService idempotencyService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        idempotencyService = new IdempotencyService(idempotencyRecordRepository, objectMapper);
    }

    @Test
    void shouldFormatGroupScopedIdentifiersAndNormalizeKeys() {
        assertEquals("CREATE_EXPENSE:group-1", IdempotencyService.expenseScope("group-1"));
        assertEquals("CREATE_SETTLEMENT:group-1", IdempotencyService.settlementScope("group-1"));
        assertEquals("abc-123", idempotencyService.normalizeAndValidateKey("  abc-123  "));

        assertThrows(IllegalArgumentException.class,
                () -> idempotencyService.normalizeAndValidateKey(null));
        assertThrows(IllegalArgumentException.class,
                () -> idempotencyService.normalizeAndValidateKey("   "));
        assertThrows(IllegalArgumentException.class,
                () -> idempotencyService.normalizeAndValidateKey("k".repeat(129)));
    }

    @Test
    void shouldProduceIdenticalExpenseHashRegardlessOfJsonPropertyOrderOrWhitespace() {
        String jsonOrderOne = """
                {
                  "payerUserId": " user-1 ",
                  "description": " Dinner ",
                  "amountMinor": 2500,
                  "currency": "inr",
                  "splitType": "equal",
                  "shares": [
                    { "userId": " user-1 " },
                    { "userId": "user-2", "shareMinor": null }
                  ]
                }
                """;

        String jsonOrderTwo = """
                {
                  "shares": [
                    { "shareMinor": null, "userId": "user-1" },
                    { "userId": " user-2 " }
                  ],
                  "splitType": "EQUAL",
                  "currency": "INR",
                  "amountMinor": 2500,
                  "description": "Dinner",
                  "payerUserId": "user-1"
                }
                """;

        CreateExpenseRequest req1 = objectMapper.readValue(jsonOrderOne, CreateExpenseRequest.class);
        CreateExpenseRequest req2 = objectMapper.readValue(jsonOrderTwo, CreateExpenseRequest.class);

        String hash1 = idempotencyService.hashExpenseRequest("group-1", req1);
        String hash2 = idempotencyService.hashExpenseRequest("group-1", req2);

        assertEquals(64, hash1.length());
        assertEquals(hash1, hash2);

        // Changing participant order changes remainder assignment order, so hash must differ.
        CreateExpenseRequest reorderedShares = objectMapper.readValue("""
                {
                  "payerUserId": "user-1",
                  "description": "Dinner",
                  "amountMinor": 2500,
                  "currency": "INR",
                  "splitType": "EQUAL",
                  "shares": [
                    { "userId": "user-2" },
                    { "userId": "user-1" }
                  ]
                }
                """, CreateExpenseRequest.class);

        assertNotEquals(hash1, idempotencyService.hashExpenseRequest("group-1", reorderedShares));
    }

    @Test
    void shouldProduceIdenticalSettlementHashRegardlessOfPropertyOrder() {
        SettlementRequest req1 = objectMapper.readValue("""
                {
                  "fromUserId": " user-2 ",
                  "toUserId": "user-1",
                  "amountMinor": 5000,
                  "currency": "inr"
                }
                """, SettlementRequest.class);

        SettlementRequest req2 = objectMapper.readValue("""
                {
                  "currency": "INR",
                  "amountMinor": 5000,
                  "toUserId": " user-1 ",
                  "fromUserId": "user-2"
                }
                """, SettlementRequest.class);

        String hash1 = idempotencyService.hashSettlementRequest("group-1", req1);
        String hash2 = idempotencyService.hashSettlementRequest("group-1", req2);

        assertEquals(hash1, hash2);

        req2.setAmountMinor(5001L);
        assertNotEquals(hash1, idempotencyService.hashSettlementRequest("group-1", req2));
    }

    @Test
    void shouldReplayPersistedStatusAndBodyForExpenseAndSettlement() {
        ExpenseResponse expense = new ExpenseResponse(
                UUID.randomUUID(),
                "group-1",
                "user-1",
                "Dinner",
                2500L,
                2500L,
                "INR",
                "ACTIVE",
                Instant.parse("2026-01-01T10:00:00Z")
        );

        IdempotencyRecord expenseRecord = new IdempotencyRecord();
        expenseRecord.setIdempotencyKey("key-1");
        expenseRecord.setEndpoint("CREATE_EXPENSE:group-1");
        expenseRecord.setRequestHash("hash-abc");
        expenseRecord.setResponseStatus(201);
        expenseRecord.setResponseBody(objectMapper.writeValueAsString(expense));

        when(idempotencyRecordRepository.findByIdempotencyKeyAndEndpoint("key-1", "CREATE_EXPENSE:group-1"))
                .thenReturn(Optional.of(expenseRecord));

        IdempotencyService.IdempotencyResult<ExpenseResponse> expenseReplay =
                idempotencyService.findReplayAfterLock(
                        "key-1",
                        "CREATE_EXPENSE:group-1",
                        "hash-abc",
                        ExpenseResponse.class
                ).orElseThrow();

        verify(idempotencyRecordRepository).acquireTransactionLock("CREATE_EXPENSE:group-1", "key-1");
        assertEquals(201, expenseReplay.statusCode());
        assertEquals(expense.getId(), expenseReplay.body().getId());
        assertEquals(expense.getEffectiveAmountMinor(), expenseReplay.body().getEffectiveAmountMinor());

        SettlementResponse settlement = new SettlementResponse(
                UUID.randomUUID(),
                "group-1",
                "user-2",
                "user-1",
                1500L,
                "INR",
                "RECORDED",
                Instant.parse("2026-01-01T11:00:00Z")
        );

        IdempotencyRecord settlementRecord = new IdempotencyRecord();
        settlementRecord.setIdempotencyKey("key-2");
        settlementRecord.setEndpoint("CREATE_SETTLEMENT:group-1");
        settlementRecord.setRequestHash("hash-xyz");
        settlementRecord.setResponseStatus(201);
        settlementRecord.setResponseBody(objectMapper.writeValueAsString(settlement));

        when(idempotencyRecordRepository.findByIdempotencyKeyAndEndpoint("key-2", "CREATE_SETTLEMENT:group-1"))
                .thenReturn(Optional.of(settlementRecord));

        IdempotencyService.IdempotencyResult<SettlementResponse> settlementReplay =
                idempotencyService.findReplayAfterLock(
                        "key-2",
                        "CREATE_SETTLEMENT:group-1",
                        "hash-xyz",
                        SettlementResponse.class
                ).orElseThrow();

        assertEquals(201, settlementReplay.statusCode());
        assertEquals(settlement.getId(), settlementReplay.body().getId());
        assertEquals("RECORDED", settlementReplay.body().getStatus());
    }

    @Test
    void shouldThrowConflictWhenExistingRecordHasDifferentHashAndSaveNewResponse() {
        IdempotencyRecord existing = new IdempotencyRecord();
        existing.setIdempotencyKey("key-1");
        existing.setEndpoint("CREATE_EXPENSE:group-1");
        existing.setRequestHash("hash-original");
        existing.setResponseStatus(201);
        existing.setResponseBody("{}");

        when(idempotencyRecordRepository.findByIdempotencyKeyAndEndpoint("key-1", "CREATE_EXPENSE:group-1"))
                .thenReturn(Optional.of(existing));

        assertThrows(
                IdempotencyConflictException.class,
                () -> idempotencyService.findReplayAfterLock(
                        "key-1",
                        "CREATE_EXPENSE:group-1",
                        "hash-different",
                        ExpenseResponse.class
                )
        );

        ExpenseResponse created = new ExpenseResponse(
                UUID.randomUUID(),
                "group-1",
                "user-1",
                "Coffee",
                300L,
                300L,
                "INR",
                "ACTIVE",
                Instant.now()
        );

        idempotencyService.saveResponse("key-new", "CREATE_EXPENSE:group-1", "hash-new", 201, created);

        ArgumentCaptor<IdempotencyRecord> captor = ArgumentCaptor.forClass(IdempotencyRecord.class);
        verify(idempotencyRecordRepository).save(captor.capture());
        assertEquals("key-new", captor.getValue().getIdempotencyKey());
        assertEquals("CREATE_EXPENSE:group-1", captor.getValue().getEndpoint());
        assertEquals("hash-new", captor.getValue().getRequestHash());
        assertEquals(201, captor.getValue().getResponseStatus());
    }
}
