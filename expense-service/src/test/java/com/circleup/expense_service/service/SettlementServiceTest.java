package com.circleup.expense_service.service;

import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.entity.Settlement;
import com.circleup.expense_service.repository.IdempotencyRecordRepository;
import com.circleup.expense_service.repository.SettlementRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SettlementServiceTest {

    @Mock
    private SettlementRepository settlementRepository;

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private OutboxService outboxService;

    @Mock
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Mock
    private EntityManager entityManager;

    private SettlementService settlementService;

    @BeforeEach
    void setUp() {
        IdempotencyService idempotencyService = new IdempotencyService(
                idempotencyRecordRepository,
                new ObjectMapper()
        );
        settlementService = new SettlementService(
                settlementRepository,
                auditLogService,
                outboxService,
                idempotencyService,
                entityManager
        );
    }

    @Test
    void shouldCreateSettlementAndRecordAuditAndOutbox() {
        UUID settlementId = UUID.randomUUID();
        when(settlementRepository.save(any(Settlement.class))).thenAnswer(inv -> {
            Settlement settlement = inv.getArgument(0);
            ReflectionTestUtils.setField(settlement, "id", settlementId);
            ReflectionTestUtils.setField(settlement, "createdAt", Instant.now());
            return settlement;
        });

        SettlementRequest request = new SettlementRequest();
        request.setFromUserId("user-2");
        request.setToUserId("user-1");
        request.setAmountMinor(5000L);
        request.setCurrency("inr");

        SettlementResponse response = settlementService.createSettlement("group-1", request, "settle-key-1");

        assertEquals(settlementId, response.getId());
        assertEquals("RECORDED", response.getStatus());
        verify(auditLogService).record(
                eq("user-2"),
                eq("SETTLEMENT_RECORDED"),
                eq(settlementId),
                eq("Settlement recorded"),
                any()
        );
        verify(outboxService).recordEvent(
                eq("SETTLEMENT_RECORDED"),
                eq(settlementId),
                any()
        );
    }

    @Test
    void shouldCancelRecordedSettlementWithoutDeleting() {
        UUID settlementId = UUID.randomUUID();
        Settlement settlement = buildSettlement(settlementId, "RECORDED");

        when(settlementRepository.findById(settlementId)).thenReturn(Optional.of(settlement));
        when(settlementRepository.save(any(Settlement.class))).thenAnswer(inv -> inv.getArgument(0));

        SettlementResponse response = settlementService.cancelSettlement(settlementId);

        assertEquals("CANCELLED", response.getStatus());
        verify(settlementRepository).save(settlement);
        verify(settlementRepository, never()).delete(any());
        verify(settlementRepository, never()).deleteById(any());
        verify(auditLogService).record(
                eq("user-2"),
                eq("SETTLEMENT_CANCELLED"),
                eq(settlementId),
                eq("Settlement cancelled"),
                any()
        );
        verify(outboxService).recordEvent(
                eq("SETTLEMENT_CANCELLED"),
                eq(settlementId),
                any()
        );
    }

    @Test
    void shouldRejectRepeatedSettlementCancellation() {
        UUID settlementId = UUID.randomUUID();
        Settlement settlement = buildSettlement(settlementId, "CANCELLED");

        when(settlementRepository.findById(settlementId)).thenReturn(Optional.of(settlement));

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> settlementService.cancelSettlement(settlementId)
        );

        assertEquals("Settlement is already cancelled", ex.getMessage());
        verify(settlementRepository, never()).save(any());
    }

    @Test
    void shouldRejectCancellationForInvalidSettlementStatus() {
        UUID settlementId = UUID.randomUUID();
        Settlement pendingSettlement = buildSettlement(settlementId, "PENDING");

        when(settlementRepository.findById(settlementId)).thenReturn(Optional.of(pendingSettlement));

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> settlementService.cancelSettlement(settlementId)
        );

        assertEquals("Only recorded settlements can be cancelled", ex.getMessage());
        verify(settlementRepository, never()).save(any());
    }

    @Test
    void shouldRejectCancellationWhenSettlementStatusIsNull() {
        UUID settlementId = UUID.randomUUID();
        Settlement nullStatusSettlement = buildSettlement(settlementId, null);

        when(settlementRepository.findById(settlementId)).thenReturn(Optional.of(nullStatusSettlement));

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> settlementService.cancelSettlement(settlementId)
        );

        assertEquals("Only recorded settlements can be cancelled", ex.getMessage());
        verify(settlementRepository, never()).save(any());
    }

    @Test
    void shouldThrowNotFoundWhenCancellingMissingSettlement() {
        UUID settlementId = UUID.randomUUID();
        when(settlementRepository.findById(settlementId)).thenReturn(Optional.empty());

        assertThrows(
                NoSuchElementException.class,
                () -> settlementService.cancelSettlement(settlementId)
        );
    }

    @Test
    void shouldRejectInvalidSettlementAmountsIdsAndNormalizedSameUser() {
        String over100 = "u".repeat(101);

        SettlementRequest zeroAmount = validSettlementRequest();
        zeroAmount.setAmountMinor(0L);
        assertThrows(IllegalArgumentException.class,
                () -> settlementService.createSettlement("group-1", zeroAmount, "settle-zero"));

        SettlementRequest negativeAmount = validSettlementRequest();
        negativeAmount.setAmountMinor(-50L);
        assertThrows(IllegalArgumentException.class,
                () -> settlementService.createSettlement("group-1", negativeAmount, "settle-neg"));

        SettlementRequest sameUserWithSpaces = validSettlementRequest();
        sameUserWithSpaces.setFromUserId("user-1");
        sameUserWithSpaces.setToUserId(" user-1 ");
        IllegalArgumentException sameUserEx = assertThrows(
                IllegalArgumentException.class,
                () -> settlementService.createSettlement("group-1", sameUserWithSpaces, "settle-same")
        );
        assertEquals("Sender and receiver cannot be the same user", sameUserEx.getMessage());

        assertThrows(IllegalArgumentException.class,
                () -> settlementService.createSettlement("  ", validSettlementRequest(), "settle-blank-group"));
        assertThrows(IllegalArgumentException.class,
                () -> settlementService.createSettlement(over100, validSettlementRequest(), "settle-long-group"));

        SettlementRequest oversizedSender = validSettlementRequest();
        oversizedSender.setFromUserId(over100);
        assertThrows(IllegalArgumentException.class,
                () -> settlementService.createSettlement("group-1", oversizedSender, "settle-long-sender"));

        assertThrows(IllegalArgumentException.class,
                () -> settlementService.createSettlement("group-1", validSettlementRequest(), "  "));
        assertThrows(IllegalArgumentException.class,
                () -> settlementService.createSettlement("group-1", validSettlementRequest(), "s".repeat(129)));

        assertThrows(IllegalArgumentException.class,
                () -> settlementService.getSettlementsByGroup("  "));
        assertThrows(IllegalArgumentException.class,
                () -> settlementService.getSettlementsByGroup(over100));
    }

    private SettlementRequest validSettlementRequest() {
        SettlementRequest request = new SettlementRequest();
        request.setFromUserId("user-2");
        request.setToUserId("user-1");
        request.setAmountMinor(5000L);
        request.setCurrency("INR");
        return request;
    }

    private Settlement buildSettlement(UUID id, String status) {
        Settlement settlement = new Settlement();
        ReflectionTestUtils.setField(settlement, "id", id);
        ReflectionTestUtils.setField(settlement, "createdAt", Instant.now());
        settlement.setGroupId("group-1");
        settlement.setFromUserId("user-2");
        settlement.setToUserId("user-1");
        settlement.setAmountMinor(5000L);
        settlement.setCurrency("INR");
        settlement.setStatus(status);
        settlement.setCreatedBy("user-2");
        return settlement;
    }
}
