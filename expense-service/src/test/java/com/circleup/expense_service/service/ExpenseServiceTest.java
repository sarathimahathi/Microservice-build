package com.circleup.expense_service.service;

import com.circleup.expense_service.client.GroupMembershipClient;
import com.circleup.expense_service.dto.CreateExpenseAdjustmentRequest;
import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseAdjustmentResponse;
import com.circleup.expense_service.dto.ExpenseAdjustmentShareRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.entity.Expense;
import com.circleup.expense_service.entity.ExpenseAdjustment;
import com.circleup.expense_service.entity.ExpenseAdjustmentShare;
import com.circleup.expense_service.entity.ExpenseParticipant;
import com.circleup.expense_service.entity.ExpenseShare;
import com.circleup.expense_service.repository.ExpenseAdjustmentRepository;
import com.circleup.expense_service.repository.ExpenseAdjustmentShareRepository;
import com.circleup.expense_service.repository.ExpenseParticipantRepository;
import com.circleup.expense_service.repository.ExpenseRepository;
import com.circleup.expense_service.repository.ExpenseShareRepository;
import com.circleup.expense_service.repository.IdempotencyRecordRepository;
import com.circleup.expense_service.security.AuthenticatedUserProvider;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExpenseServiceTest {

    @Mock
    private ExpenseRepository expenseRepository;
    @Mock
    private ExpenseParticipantRepository participantRepository;
    @Mock
    private ExpenseShareRepository shareRepository;
    @Mock
    private ExpenseAdjustmentRepository adjustmentRepository;
    @Mock
    private ExpenseAdjustmentShareRepository adjustmentShareRepository;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private OutboxService outboxService;
    @Mock
    private IdempotencyRecordRepository idempotencyRecordRepository;
    @Mock
    private AuthenticatedUserProvider authenticatedUserProvider;
    @Mock
    private GroupMembershipClient groupMembershipClient;
    @Mock
    private EntityManager entityManager;

    private ExpenseService expenseService;

    @BeforeEach
    void setUp() {
        lenient().when(authenticatedUserProvider.getCurrentUserId()).thenReturn("user-1");
        IdempotencyService idempotencyService = new IdempotencyService(
                idempotencyRecordRepository,
                new ObjectMapper()
        );
        expenseService = new ExpenseService(
                expenseRepository,
                participantRepository,
                shareRepository,
                adjustmentRepository,
                adjustmentShareRepository,
                new SplitCalculationService(),
                auditLogService,
                outboxService,
                idempotencyService,
                authenticatedUserProvider,
                groupMembershipClient,
                entityManager
        );
    }

    @Test
    void shouldCreateExpenseAndRecordAuditAndOutbox() {
        UUID expenseId = UUID.randomUUID();
        when(expenseRepository.save(any(Expense.class))).thenAnswer(inv -> {
            Expense expense = inv.getArgument(0);
            ReflectionTestUtils.setField(expense, "id", expenseId);
            ReflectionTestUtils.setField(expense, "createdAt", Instant.now());
            return expense;
        });

        CreateExpenseRequest request = new CreateExpenseRequest();
        request.setPayerUserId("user-1");
        request.setDescription("Lunch");
        request.setAmountMinor(1000L);
        request.setCurrency("inr");
        request.setSplitType("EQUAL");

        ExpenseShareRequest s1 = new ExpenseShareRequest();
        s1.setUserId("user-1");
        ExpenseShareRequest s2 = new ExpenseShareRequest();
        s2.setUserId("user-2");
        request.setShares(List.of(s1, s2));

        ExpenseResponse response = expenseService.createExpense("group-1", request, "expense-key-1");

        assertEquals(expenseId, response.getId());
        verify(auditLogService).record(
                eq("user-1"),
                eq("EXPENSE_CREATED"),
                eq(expenseId),
                eq("Expense created"),
                any()
        );
        verify(outboxService).recordEvent(
                eq("EXPENSE_CREATED"),
                eq(expenseId),
                any()
        );
    }

    @Test
    void shouldCancelActiveExpenseWithoutDeleting() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, 10000L, "ACTIVE");

        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));
        when(expenseRepository.save(any(Expense.class))).thenAnswer(inv -> inv.getArgument(0));
        when(adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expenseId)).thenReturn(List.of());

        ExpenseResponse response = expenseService.cancelExpense(expenseId);

        assertEquals("CANCELLED", response.getStatus());
        verify(expenseRepository).save(expense);
        verify(expenseRepository, never()).delete(any());
        verify(expenseRepository, never()).deleteById(any());
        verify(auditLogService).record(
                eq("user-1"),
                eq("EXPENSE_CANCELLED"),
                eq(expenseId),
                eq("Expense cancelled"),
                any()
        );
        verify(outboxService).recordEvent(
                eq("EXPENSE_CANCELLED"),
                eq(expenseId),
                any()
        );
    }

    @Test
    void shouldRejectRepeatedExpenseCancellation() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, 10000L, "CANCELLED");

        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> expenseService.cancelExpense(expenseId)
        );

        assertEquals("Expense is already cancelled", exception.getMessage());
        verify(expenseRepository, never()).save(any());
    }

    @Test
    void shouldRejectAdjustmentWhenCallerDoesNotMatchCreatedByOrNotGroupMember() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, 10000L, "ACTIVE");
        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));
        when(participantRepository.findByExpenseId(expenseId)).thenReturn(List.of(
                participant(expenseId, "user-1", "PAYER"),
                participant(expenseId, "user-2", "PARTICIPANT")
        ));

        when(authenticatedUserProvider.getCurrentUserId()).thenReturn("user-2");

        CreateExpenseAdjustmentRequest spoofedCreator = buildAdjustmentRequest(
                "Tip",
                "user-1",
                100L,
                List.of(shareDelta("user-1", 100L))
        );

        assertThrows(
                AccessDeniedException.class,
                () -> expenseService.createAdjustment(expenseId, spoofedCreator)
        );
        verify(adjustmentRepository, never()).save(any());

        doThrow(new AccessDeniedException("User is not a member of this group"))
                .when(groupMembershipClient)
                .validateGroupAccess("group-1", "user-2");

        assertThrows(
                AccessDeniedException.class,
                () -> expenseService.getExpenseById(expenseId)
        );
    }

    @Test
    void shouldThrowNotFoundWhenCancellingMissingExpense() {
        UUID expenseId = UUID.randomUUID();
        when(expenseRepository.findById(expenseId)).thenReturn(Optional.empty());

        assertThrows(
                NoSuchElementException.class,
                () -> expenseService.cancelExpense(expenseId)
        );
    }

    @Test
    void shouldCreateAndRetrieveExpenseAdjustmentForValidOriginalParticipants() {
        UUID expenseId = UUID.randomUUID();
        UUID adjustmentId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, 10000L, "ACTIVE");

        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));
        when(participantRepository.findByExpenseId(expenseId)).thenReturn(List.of(
                participant(expenseId, "user-1", "PAYER"),
                participant(expenseId, "user-2", "PARTICIPANT")
        ));
        when(shareRepository.findByExpenseId(expenseId)).thenReturn(List.of(
                expenseShare(expenseId, "user-1", 5000L),
                expenseShare(expenseId, "user-2", 5000L)
        ));
        when(adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expenseId)).thenReturn(List.of());
        when(adjustmentRepository.save(any(ExpenseAdjustment.class))).thenAnswer(inv -> {
            ExpenseAdjustment adj = inv.getArgument(0);
            ReflectionTestUtils.setField(adj, "id", adjustmentId);
            ReflectionTestUtils.setField(adj, "createdAt", Instant.now());
            return adj;
        });
        when(adjustmentShareRepository.save(any(ExpenseAdjustmentShare.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CreateExpenseAdjustmentRequest request = buildAdjustmentRequest(
                "Added dessert",
                "user-1",
                2000L,
                List.of(
                        shareDelta("user-1", 1000L),
                        shareDelta("user-2", 1000L)
                )
        );

        ExpenseAdjustmentResponse created = expenseService.createAdjustment(expenseId, request);

        assertEquals(adjustmentId, created.getId());
        assertEquals(expenseId, created.getExpenseId());
        assertEquals("Added dessert", created.getReason());
        assertEquals(2000L, created.getAmountDeltaMinor());
        assertEquals("user-1", created.getCreatedBy());
        assertEquals(2, created.getShares().size());

        ExpenseAdjustment savedAdj = new ExpenseAdjustment();
        ReflectionTestUtils.setField(savedAdj, "id", adjustmentId);
        savedAdj.setExpenseId(expenseId);
        savedAdj.setReason("Added dessert");
        savedAdj.setAmountDeltaMinor(2000L);
        savedAdj.setCreatedBy("user-1");

        ExpenseAdjustmentShare s1 = new ExpenseAdjustmentShare();
        s1.setAdjustmentId(adjustmentId);
        s1.setUserId("user-1");
        s1.setShareDeltaMinor(1000L);

        ExpenseAdjustmentShare s2 = new ExpenseAdjustmentShare();
        s2.setAdjustmentId(adjustmentId);
        s2.setUserId("user-2");
        s2.setShareDeltaMinor(1000L);

        when(adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expenseId))
                .thenReturn(List.of(savedAdj));
        when(adjustmentShareRepository.findByAdjustmentIdIn(List.of(adjustmentId)))
                .thenReturn(List.of(s1, s2));

        List<ExpenseAdjustmentResponse> history = expenseService.getAdjustmentsByExpense(expenseId);
        assertEquals(1, history.size());
        assertEquals(2, history.get(0).getShares().size());
    }

    @Test
    void shouldRejectAdjustmentWithUnknownParticipant() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, 10000L, "ACTIVE");

        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));
        when(participantRepository.findByExpenseId(expenseId)).thenReturn(List.of(
                participant(expenseId, "user-1", "PAYER"),
                participant(expenseId, "user-2", "PARTICIPANT")
        ));

        CreateExpenseAdjustmentRequest request = buildAdjustmentRequest(
                "Tip update",
                "user-1",
                2000L,
                List.of(
                        shareDelta("user-1", 1000L),
                        shareDelta("user-99", 1000L)
                )
        );

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> expenseService.createAdjustment(expenseId, request)
        );
        assertEquals(
                "User is not a participant of the original expense: user-99",
                ex.getMessage()
        );
        verify(adjustmentRepository, never()).save(any());
    }

    @Test
    void shouldRejectAdjustmentWithDuplicateParticipant() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, 10000L, "ACTIVE");

        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));
        when(participantRepository.findByExpenseId(expenseId)).thenReturn(List.of(
                participant(expenseId, "user-1", "PAYER"),
                participant(expenseId, "user-2", "PARTICIPANT")
        ));

        CreateExpenseAdjustmentRequest request = buildAdjustmentRequest(
                "Tip update",
                "user-1",
                2000L,
                List.of(
                        shareDelta("user-1", 1000L),
                        shareDelta("user-1", 1000L)
                )
        );

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> expenseService.createAdjustment(expenseId, request)
        );
        assertEquals("Duplicate participant found in adjustment", ex.getMessage());
        verify(adjustmentRepository, never()).save(any());
    }

    @Test
    void shouldRejectZeroAdjustmentAmount() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, 10000L, "ACTIVE");
        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));

        CreateExpenseAdjustmentRequest request = buildAdjustmentRequest(
                "No change",
                "user-1",
                0L,
                List.of(shareDelta("user-1", 0L))
        );

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> expenseService.createAdjustment(expenseId, request)
        );
        assertEquals("Adjustment amount must be non-zero", ex.getMessage());
    }

    @Test
    void shouldRejectAdjustmentWhenShareDeltasDoNotMatchTotal() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, 10000L, "ACTIVE");
        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));
        when(participantRepository.findByExpenseId(expenseId)).thenReturn(List.of(
                participant(expenseId, "user-1", "PAYER"),
                participant(expenseId, "user-2", "PARTICIPANT")
        ));

        CreateExpenseAdjustmentRequest request = buildAdjustmentRequest(
                "Tip update",
                "user-1",
                2000L,
                List.of(
                        shareDelta("user-1", 500L),
                        shareDelta("user-2", 500L)
                )
        );

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> expenseService.createAdjustment(expenseId, request)
        );
        assertEquals("Participant share changes must equal adjustment amount", ex.getMessage());
    }

    @Test
    void shouldRejectAdjustmentMakingResultingExpenseNonPositive() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, 5000L, "ACTIVE");
        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));
        when(participantRepository.findByExpenseId(expenseId)).thenReturn(List.of(
                participant(expenseId, "user-1", "PAYER"),
                participant(expenseId, "user-2", "PARTICIPANT")
        ));
        when(adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expenseId)).thenReturn(List.of());

        CreateExpenseAdjustmentRequest request = buildAdjustmentRequest(
                "Too large discount",
                "user-1",
                -5000L,
                List.of(
                        shareDelta("user-1", -2500L),
                        shareDelta("user-2", -2500L)
                )
        );

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> expenseService.createAdjustment(expenseId, request)
        );
        assertEquals("Resulting expense amount must be positive", ex.getMessage());
    }

    @Test
    void shouldRejectAdjustmentOnCancelledExpense() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, 5000L, "CANCELLED");
        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));

        CreateExpenseAdjustmentRequest request = buildAdjustmentRequest(
                "Correction",
                "user-1",
                500L,
                List.of(shareDelta("user-1", 500L))
        );

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> expenseService.createAdjustment(expenseId, request)
        );
        assertEquals("Only active expenses can be adjusted", ex.getMessage());
    }

    @Test
    void shouldAllowValidShareReductionWithoutGoingNegative() {
        UUID expenseId = UUID.randomUUID();
        UUID adjustmentId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, 10000L, "ACTIVE");

        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));
        when(participantRepository.findByExpenseId(expenseId)).thenReturn(List.of(
                participant(expenseId, "user-1", "PAYER"),
                participant(expenseId, "user-2", "PARTICIPANT")
        ));
        when(shareRepository.findByExpenseId(expenseId)).thenReturn(List.of(
                expenseShare(expenseId, "user-1", 5000L),
                expenseShare(expenseId, "user-2", 5000L)
        ));
        when(adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expenseId)).thenReturn(List.of());
        when(adjustmentRepository.save(any(ExpenseAdjustment.class))).thenAnswer(inv -> {
            ExpenseAdjustment adj = inv.getArgument(0);
            ReflectionTestUtils.setField(adj, "id", adjustmentId);
            ReflectionTestUtils.setField(adj, "createdAt", Instant.now());
            return adj;
        });
        when(adjustmentShareRepository.save(any(ExpenseAdjustmentShare.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CreateExpenseAdjustmentRequest request = buildAdjustmentRequest(
                "Coupon applied",
                "user-1",
                -5000L,
                List.of(
                        shareDelta("user-1", 0L),
                        shareDelta("user-2", -5000L)
                )
        );

        ExpenseAdjustmentResponse response = expenseService.createAdjustment(expenseId, request);

        assertEquals(adjustmentId, response.getId());
        assertEquals(-5000L, response.getAmountDeltaMinor());
        verify(adjustmentRepository).save(any(ExpenseAdjustment.class));
    }

    @Test
    void shouldRejectShareReductionMakingParticipantEffectiveShareNegative() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, 10000L, "ACTIVE");

        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));
        when(participantRepository.findByExpenseId(expenseId)).thenReturn(List.of(
                participant(expenseId, "user-1", "PAYER"),
                participant(expenseId, "user-2", "PARTICIPANT")
        ));
        when(shareRepository.findByExpenseId(expenseId)).thenReturn(List.of(
                expenseShare(expenseId, "user-1", 8000L),
                expenseShare(expenseId, "user-2", 2000L)
        ));
        when(adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expenseId)).thenReturn(List.of());

        CreateExpenseAdjustmentRequest request = buildAdjustmentRequest(
                "Over-reduction on user-2",
                "user-1",
                -3000L,
                List.of(
                        shareDelta("user-1", 0L),
                        shareDelta("user-2", -3000L)
                )
        );

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> expenseService.createAdjustment(expenseId, request)
        );
        assertEquals("Resulting share cannot be negative for user: user-2", ex.getMessage());
        verify(adjustmentRepository, never()).save(any());
    }

    @Test
    void shouldRejectLaterAdjustmentMakingParticipantEffectiveShareNegative() {
        UUID expenseId = UUID.randomUUID();
        UUID previousAdjustmentId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, 10000L, "ACTIVE");

        ExpenseAdjustment previousAdjustment = new ExpenseAdjustment();
        ReflectionTestUtils.setField(previousAdjustment, "id", previousAdjustmentId);
        previousAdjustment.setExpenseId(expenseId);
        previousAdjustment.setAmountDeltaMinor(-2000L);

        ExpenseAdjustmentShare prevShare1 = new ExpenseAdjustmentShare();
        prevShare1.setAdjustmentId(previousAdjustmentId);
        prevShare1.setUserId("user-1");
        prevShare1.setShareDeltaMinor(0L);

        ExpenseAdjustmentShare prevShare2 = new ExpenseAdjustmentShare();
        prevShare2.setAdjustmentId(previousAdjustmentId);
        prevShare2.setUserId("user-2");
        prevShare2.setShareDeltaMinor(-2000L);

        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));
        when(participantRepository.findByExpenseId(expenseId)).thenReturn(List.of(
                participant(expenseId, "user-1", "PAYER"),
                participant(expenseId, "user-2", "PARTICIPANT")
        ));
        when(shareRepository.findByExpenseId(expenseId)).thenReturn(List.of(
                expenseShare(expenseId, "user-1", 7000L),
                expenseShare(expenseId, "user-2", 3000L)
        ));
        when(adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expenseId))
                .thenReturn(List.of(previousAdjustment));
        when(adjustmentShareRepository.findByAdjustmentIdIn(List.of(previousAdjustmentId)))
                .thenReturn(List.of(prevShare1, prevShare2));

        CreateExpenseAdjustmentRequest laterRequest = buildAdjustmentRequest(
                "Second discount",
                "user-1",
                -1500L,
                List.of(
                        shareDelta("user-1", 0L),
                        shareDelta("user-2", -1500L)
                )
        );

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> expenseService.createAdjustment(expenseId, laterRequest)
        );
        assertEquals("Resulting share cannot be negative for user: user-2", ex.getMessage());
        verify(adjustmentRepository, never()).save(any());
    }

    @Test
    void shouldRejectOversizedAdjustmentReason() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, 10000L, "ACTIVE");
        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));

        CreateExpenseAdjustmentRequest oversizedReasonRequest = buildAdjustmentRequest(
                "r".repeat(501),
                "user-1",
                1000L,
                List.of(shareDelta("user-1", 500L), shareDelta("user-2", 500L))
        );

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> expenseService.createAdjustment(expenseId, oversizedReasonRequest)
        );
        assertEquals("Adjustment reason must not exceed 500 characters", ex.getMessage());
    }

    @Test
    void shouldRejectNullShareElementAndDuplicateTrimmedParticipantOnCreate() {
        CreateExpenseRequest withNullShare = validEqualExpenseRequest();
        withNullShare.setShares(Arrays.asList(shareInput("user-1", null, null), null));

        IllegalArgumentException nullEx = assertThrows(
                IllegalArgumentException.class,
                () -> expenseService.createExpense("group-1", withNullShare, "key-null-share")
        );
        assertEquals("Share entry cannot be null", nullEx.getMessage());

        CreateExpenseRequest withDuplicateTrimmed = validEqualExpenseRequest();
        withDuplicateTrimmed.setShares(List.of(
                shareInput("user-1", null, null),
                shareInput(" user-1 ", null, null)
        ));

        IllegalArgumentException dupEx = assertThrows(
                IllegalArgumentException.class,
                () -> expenseService.createExpense("group-1", withDuplicateTrimmed, "key-dup")
        );
        assertEquals("Duplicate participant found", dupEx.getMessage());
    }

    @Test
    void shouldRejectBlankAndOversizedIdsAndDescription() {
        String over100 = "x".repeat(101);
        String over255 = "d".repeat(256);

        assertThrows(IllegalArgumentException.class,
                () -> expenseService.createExpense("   ", validEqualExpenseRequest(), "key-blank-group"));
        assertThrows(IllegalArgumentException.class,
                () -> expenseService.createExpense(over100, validEqualExpenseRequest(), "key-long-group"));

        CreateExpenseRequest oversizedPayer = validEqualExpenseRequest();
        oversizedPayer.setPayerUserId(over100);
        assertThrows(IllegalArgumentException.class,
                () -> expenseService.createExpense("group-1", oversizedPayer, "key-long-payer"));

        CreateExpenseRequest oversizedParticipant = validEqualExpenseRequest();
        oversizedParticipant.setShares(List.of(shareInput(over100, null, null)));
        assertThrows(IllegalArgumentException.class,
                () -> expenseService.createExpense("group-1", oversizedParticipant, "key-long-part"));

        CreateExpenseRequest oversizedDesc = validEqualExpenseRequest();
        oversizedDesc.setDescription(over255);
        IllegalArgumentException descEx = assertThrows(
                IllegalArgumentException.class,
                () -> expenseService.createExpense("group-1", oversizedDesc, "key-long-desc")
        );
        assertEquals("Description must not exceed 255 characters", descEx.getMessage());

        assertThrows(IllegalArgumentException.class,
                () -> expenseService.createExpense("group-1", validEqualExpenseRequest(), "   "));
        assertThrows(IllegalArgumentException.class,
                () -> expenseService.createExpense("group-1", validEqualExpenseRequest(), "k".repeat(129)));

        assertThrows(IllegalArgumentException.class,
                () -> expenseService.getExpensesByGroup("  "));
        assertThrows(IllegalArgumentException.class,
                () -> expenseService.getExpensesByGroup(over100));
    }

    @Test
    void shouldRejectNegativeAndZeroExpenseAmountAndInvalidPercentage() {
        CreateExpenseRequest zeroAmount = validEqualExpenseRequest();
        zeroAmount.setAmountMinor(0L);
        assertThrows(IllegalArgumentException.class,
                () -> expenseService.createExpense("group-1", zeroAmount, "key-zero"));

        CreateExpenseRequest negativeAmount = validEqualExpenseRequest();
        negativeAmount.setAmountMinor(-100L);
        assertThrows(IllegalArgumentException.class,
                () -> expenseService.createExpense("group-1", negativeAmount, "key-neg"));

        CreateExpenseRequest badPercentage = validEqualExpenseRequest();
        badPercentage.setSplitType("PERCENTAGE");
        badPercentage.setShares(List.of(
                shareInput("user-1", null, 5000),
                shareInput("user-2", null, 4000)
        ));
        assertThrows(IllegalArgumentException.class,
                () -> expenseService.createExpense("group-1", badPercentage, "key-pct"));
    }

    @Test
    void shouldConvertAdjustmentOverflowToIllegalArgumentException() {
        UUID expenseId = UUID.randomUUID();
        Expense expense = buildExpense(expenseId, Long.MAX_VALUE - 10, "ACTIVE");

        when(expenseRepository.findById(expenseId)).thenReturn(Optional.of(expense));
        when(participantRepository.findByExpenseId(expenseId)).thenReturn(List.of(
                participant(expenseId, "user-1", "PAYER"),
                participant(expenseId, "user-2", "PARTICIPANT")
        ));
        when(adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expenseId)).thenReturn(List.of());

        CreateExpenseAdjustmentRequest overflowRequest = buildAdjustmentRequest(
                "Overflow test",
                "user-1",
                100L,
                List.of(shareDelta("user-1", 100L))
        );

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> expenseService.createAdjustment(expenseId, overflowRequest)
        );
        assertEquals("Adjustment overflows resulting expense amount", ex.getMessage());
        verify(adjustmentRepository, never()).save(any());
    }

    private CreateExpenseRequest validEqualExpenseRequest() {
        CreateExpenseRequest request = new CreateExpenseRequest();
        request.setPayerUserId("user-1");
        request.setDescription("Dinner");
        request.setAmountMinor(1000L);
        request.setCurrency("INR");
        request.setSplitType("EQUAL");
        request.setShares(List.of(
                shareInput("user-1", null, null),
                shareInput("user-2", null, null)
        ));
        return request;
    }

    private ExpenseShareRequest shareInput(String userId, Long shareMinor, Integer basisPoints) {
        ExpenseShareRequest share = new ExpenseShareRequest();
        share.setUserId(userId);
        share.setShareMinor(shareMinor);
        share.setPercentageBasisPoints(basisPoints);
        return share;
    }

    private Expense buildExpense(UUID id, long amountMinor, String status) {
        Expense expense = new Expense();
        ReflectionTestUtils.setField(expense, "id", id);
        ReflectionTestUtils.setField(expense, "createdAt", Instant.now());
        expense.setGroupId("group-1");
        expense.setPayerUserId("user-1");
        expense.setDescription("Dinner");
        expense.setAmountMinor(amountMinor);
        expense.setCurrency("INR");
        expense.setCreatedBy("user-1");
        expense.setStatus(status);
        return expense;
    }

    private CreateExpenseAdjustmentRequest buildAdjustmentRequest(
            String reason,
            String createdBy,
            Long amountDeltaMinor,
            List<ExpenseAdjustmentShareRequest> shares) {

        CreateExpenseAdjustmentRequest request = new CreateExpenseAdjustmentRequest();
        request.setReason(reason);
        request.setCreatedBy(createdBy);
        request.setAmountDeltaMinor(amountDeltaMinor);
        request.setShares(shares);
        return request;
    }

    private ExpenseAdjustmentShareRequest shareDelta(String userId, Long delta) {
        ExpenseAdjustmentShareRequest share = new ExpenseAdjustmentShareRequest();
        share.setUserId(userId);
        share.setShareDeltaMinor(delta);
        return share;
    }

    private ExpenseParticipant participant(UUID expenseId, String userId, String role) {
        ExpenseParticipant participant = new ExpenseParticipant();
        participant.setExpenseId(expenseId);
        participant.setUserId(userId);
        participant.setRole(role);
        return participant;
    }

    private ExpenseShare expenseShare(UUID expenseId, String userId, long shareMinor) {
        ExpenseShare share = new ExpenseShare();
        share.setExpenseId(expenseId);
        share.setUserId(userId);
        share.setShareMinor(shareMinor);
        share.setSplitType("CUSTOM");
        return share;
    }
}
