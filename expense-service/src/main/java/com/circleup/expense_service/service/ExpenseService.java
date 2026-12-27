package com.circleup.expense_service.service;

import com.circleup.expense_service.client.GroupMembershipClient;
import com.circleup.expense_service.dto.CreateExpenseAdjustmentRequest;
import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseAdjustmentResponse;
import com.circleup.expense_service.dto.ExpenseAdjustmentShareRequest;
import com.circleup.expense_service.dto.ExpenseAdjustmentShareResponse;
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
import com.circleup.expense_service.security.AuthenticatedUserProvider;
import jakarta.persistence.EntityManager;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class ExpenseService {
    private static final int MAX_ID_LENGTH = 100;
    private static final int MAX_DESCRIPTION_LENGTH = 255;
    private static final int MAX_ADJUSTMENT_REASON_LENGTH = 500;

    private final EntityManager entityManager;
    private final ExpenseRepository expenseRepository;
    private final ExpenseParticipantRepository participantRepository;
    private final ExpenseShareRepository shareRepository;
    private final ExpenseAdjustmentRepository adjustmentRepository;
    private final ExpenseAdjustmentShareRepository adjustmentShareRepository;
    private final SplitCalculationService splitCalculationService;
    private final AuditLogService auditLogService;
    private final OutboxService outboxService;
    private final IdempotencyService idempotencyService;
    private final AuthenticatedUserProvider authenticatedUserProvider;
    private final GroupMembershipClient groupMembershipClient;

    public ExpenseService(
            ExpenseRepository expenseRepository,
            ExpenseParticipantRepository participantRepository,
            ExpenseShareRepository shareRepository,
            ExpenseAdjustmentRepository adjustmentRepository,
            ExpenseAdjustmentShareRepository adjustmentShareRepository,
            SplitCalculationService splitCalculationService,
            AuditLogService auditLogService,
            OutboxService outboxService,
            IdempotencyService idempotencyService,
            AuthenticatedUserProvider authenticatedUserProvider,
            GroupMembershipClient groupMembershipClient,
            EntityManager entityManager) {

        this.expenseRepository = expenseRepository;
        this.participantRepository = participantRepository;
        this.shareRepository = shareRepository;
        this.adjustmentRepository = adjustmentRepository;
        this.adjustmentShareRepository = adjustmentShareRepository;
        this.splitCalculationService = splitCalculationService;
        this.auditLogService = auditLogService;
        this.outboxService = outboxService;
        this.idempotencyService = idempotencyService;
        this.authenticatedUserProvider = authenticatedUserProvider;
        this.groupMembershipClient = groupMembershipClient;
        this.entityManager = entityManager;
    }

    @Transactional
    public ExpenseResponse createExpense(
            String groupId,
            CreateExpenseRequest request,
            String idempotencyKey) {

        return createExpenseInternal(groupId, request, idempotencyKey).body();
    }

    @Transactional
    public IdempotencyService.IdempotencyResult<ExpenseResponse> createExpenseWithStatus(
            String groupId,
            CreateExpenseRequest request,
            String idempotencyKey) {

        return createExpenseInternal(groupId, request, idempotencyKey);
    }

    private IdempotencyService.IdempotencyResult<ExpenseResponse> createExpenseInternal(
            String groupId,
            CreateExpenseRequest request,
            String idempotencyKey) {

        validateRequest(groupId, request);

        String normalizedGroupId = groupId.trim();
        String callerUserId = authenticatedUserProvider.getCurrentUserId();
        String normalizedPayerUserId = request.getPayerUserId().trim();

        Set<String> memberIds = new HashSet<>();
        memberIds.add(callerUserId);
        memberIds.add(normalizedPayerUserId);
        for (ExpenseShareRequest share : request.getShares()) {
            memberIds.add(share.getUserId().trim());
        }
        groupMembershipClient.validateGroupMembers(normalizedGroupId, callerUserId, memberIds);

        String normalizedKey = idempotencyService.normalizeAndValidateKey(idempotencyKey);
        String scope = IdempotencyService.expenseScope(normalizedGroupId);
        String requestHash = idempotencyService.hashExpenseRequest(normalizedGroupId, request);

        Optional<IdempotencyService.IdempotencyResult<ExpenseResponse>> replay =
                idempotencyService.findReplayAfterLock(
                        normalizedKey,
                        scope,
                        requestHash,
                        ExpenseResponse.class
                );
        if (replay.isPresent()) {
            return replay.get();
        }

        String normalizedDescription = request.getDescription().trim();
        String normalizedCurrency = request.getCurrency().trim().toUpperCase();
        String normalizedSplitType = request.getSplitType().trim().toUpperCase();

        List<ExpenseShareRequest> calculatedShares =
                splitCalculationService.calculateSplits(
                        request.getAmountMinor(),
                        normalizedSplitType,
                        request.getShares()
                );

        Expense expense = new Expense();
        expense.setGroupId(normalizedGroupId);
        expense.setPayerUserId(normalizedPayerUserId);
        expense.setDescription(normalizedDescription);
        expense.setAmountMinor(request.getAmountMinor());
        expense.setCurrency(normalizedCurrency);
        expense.setCreatedBy(callerUserId);
        expense.setStatus("ACTIVE");

        Expense savedExpense = expenseRepository.save(expense);

        Set<String> participantIds = new HashSet<>();
        List<Map<String, Object>> shareDetails = new ArrayList<>();

        for (ExpenseShareRequest shareRequest : calculatedShares) {
            String participantUserId = shareRequest.getUserId().trim();

            ExpenseShare share = new ExpenseShare();
            share.setExpenseId(savedExpense.getId());
            share.setUserId(participantUserId);
            share.setShareMinor(shareRequest.getShareMinor());
            share.setSplitType(normalizedSplitType);
            share.setPercentageBasisPoints(
                    shareRequest.getPercentageBasisPoints()
            );

            shareRepository.save(share);

            Map<String, Object> shareDetail = new LinkedHashMap<>();
            shareDetail.put("userId", participantUserId);
            shareDetail.put("shareMinor", shareRequest.getShareMinor());
            shareDetails.add(shareDetail);

            ExpenseParticipant participant = new ExpenseParticipant();
            participant.setExpenseId(savedExpense.getId());
            participant.setUserId(participantUserId);
            participant.setRole(
                    participantUserId.equals(normalizedPayerUserId)
                            ? "PAYER"
                            : "PARTICIPANT"
            );

            participantRepository.save(participant);
            participantIds.add(participantUserId);
        }

        if (!participantIds.contains(normalizedPayerUserId)) {
            ExpenseParticipant payer = new ExpenseParticipant();
            payer.setExpenseId(savedExpense.getId());
            payer.setUserId(normalizedPayerUserId);
            payer.setRole("PAYER");

            participantRepository.save(payer);
        }
        entityManager.flush();
        entityManager.refresh(savedExpense);

        Map<String, Object> auditMetadata = new LinkedHashMap<>();
        auditMetadata.put("groupId", savedExpense.getGroupId());
        auditMetadata.put("payerUserId", savedExpense.getPayerUserId());
        auditMetadata.put("description", savedExpense.getDescription());
        auditMetadata.put("amountMinor", savedExpense.getAmountMinor());
        auditMetadata.put("currency", savedExpense.getCurrency());
        auditMetadata.put("splitType", normalizedSplitType);
        auditMetadata.put("shares", shareDetails);

        auditLogService.record(
                savedExpense.getCreatedBy(),
                "EXPENSE_CREATED",
                savedExpense.getId(),
                "Expense created",
                auditMetadata
        );

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("expenseId", savedExpense.getId());
        eventPayload.put("groupId", savedExpense.getGroupId());
        eventPayload.put("payerUserId", savedExpense.getPayerUserId());
        eventPayload.put("description", savedExpense.getDescription());
        eventPayload.put("amountMinor", savedExpense.getAmountMinor());
        eventPayload.put("currency", savedExpense.getCurrency());
        eventPayload.put("status", savedExpense.getStatus());
        eventPayload.put("createdBy", savedExpense.getCreatedBy());
        eventPayload.put("createdAt", savedExpense.getCreatedAt());
        eventPayload.put("shares", shareDetails);

        outboxService.recordEvent(
                "EXPENSE_CREATED",
                savedExpense.getId(),
                eventPayload
        );

        ExpenseResponse response = new ExpenseResponse(
                savedExpense.getId(),
                savedExpense.getGroupId(),
                savedExpense.getPayerUserId(),
                savedExpense.getDescription(),
                savedExpense.getAmountMinor(),
                savedExpense.getAmountMinor(),
                savedExpense.getCurrency(),
                savedExpense.getStatus(),
                savedExpense.getCreatedAt()
        );

        return idempotencyService.saveResponse(
                normalizedKey,
                scope,
                requestHash,
                HttpStatus.CREATED.value(),
                response
        );
    }

    @Transactional(readOnly = true)
    public List<ExpenseResponse> getExpensesByGroup(String groupId) {
        String normalizedGroupId = normalizeRequiredId(
                groupId,
                "Group ID is required",
                "Group ID must not exceed 100 characters"
        );
        String callerUserId = authenticatedUserProvider.getCurrentUserId();
        groupMembershipClient.validateGroupAccess(normalizedGroupId, callerUserId);

        List<Expense> expenses = expenseRepository.findByGroupIdOrderByCreatedAtDesc(normalizedGroupId);
        if (expenses.isEmpty()) {
            return List.of();
        }

        List<UUID> expenseIds = expenses.stream().map(Expense::getId).toList();
        Map<UUID, List<ExpenseAdjustment>> adjustmentsByExpenseId =
                adjustmentRepository.findByExpenseIdInOrderByCreatedAtDesc(expenseIds).stream()
                        .collect(Collectors.groupingBy(ExpenseAdjustment::getExpenseId));

        return expenses.stream()
                .map(expense -> toResponse(
                        expense,
                        adjustmentsByExpenseId.getOrDefault(expense.getId(), List.of())
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public ExpenseResponse getExpenseById(UUID expenseId) {
        String callerUserId = authenticatedUserProvider.getCurrentUserId();
        Expense expense = findExpenseOrThrow(expenseId);
        groupMembershipClient.validateGroupAccess(expense.getGroupId(), callerUserId);
        return toResponse(expense);
    }

    @Transactional
    public ExpenseResponse cancelExpense(UUID expenseId) {
        String callerUserId = authenticatedUserProvider.getCurrentUserId();
        Expense expense = findExpenseOrThrow(expenseId);
        groupMembershipClient.validateGroupAccess(expense.getGroupId(), callerUserId);

        if ("CANCELLED".equals(expense.getStatus())) {
            throw new IllegalStateException("Expense is already cancelled");
        }

        expense.setStatus("CANCELLED");
        Expense savedExpense = expenseRepository.save(expense);
        long effectiveAmountMinor = calculateEffectiveAmount(savedExpense);

        Map<String, Object> auditMetadata = new LinkedHashMap<>();
        auditMetadata.put("groupId", savedExpense.getGroupId());
        auditMetadata.put("previousStatus", "ACTIVE");
        auditMetadata.put("newStatus", savedExpense.getStatus());
        auditMetadata.put("amountMinor", savedExpense.getAmountMinor());
        auditMetadata.put("effectiveAmountMinor", effectiveAmountMinor);
        auditMetadata.put("currency", savedExpense.getCurrency());

        auditLogService.record(
                callerUserId,
                "EXPENSE_CANCELLED",
                savedExpense.getId(),
                "Expense cancelled",
                auditMetadata
        );

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("expenseId", savedExpense.getId());
        eventPayload.put("groupId", savedExpense.getGroupId());
        eventPayload.put("payerUserId", savedExpense.getPayerUserId());
        eventPayload.put("amountMinor", savedExpense.getAmountMinor());
        eventPayload.put("effectiveAmountMinor", effectiveAmountMinor);
        eventPayload.put("currency", savedExpense.getCurrency());
        eventPayload.put("status", savedExpense.getStatus());

        outboxService.recordEvent(
                "EXPENSE_CANCELLED",
                savedExpense.getId(),
                eventPayload
        );

        return new ExpenseResponse(
                savedExpense.getId(),
                savedExpense.getGroupId(),
                savedExpense.getPayerUserId(),
                savedExpense.getDescription(),
                savedExpense.getAmountMinor(),
                effectiveAmountMinor,
                savedExpense.getCurrency(),
                savedExpense.getStatus(),
                savedExpense.getCreatedAt()
        );
    }

    @Transactional
    public ExpenseAdjustmentResponse createAdjustment(
            UUID expenseId,
            CreateExpenseAdjustmentRequest request) {

        String callerUserId = authenticatedUserProvider.getCurrentUserId();
        Expense expense = findExpenseOrThrow(expenseId);
        groupMembershipClient.validateGroupAccess(expense.getGroupId(), callerUserId);

        if (!"ACTIVE".equals(expense.getStatus())) {
            throw new IllegalStateException("Only active expenses can be adjusted");
        }

        validateAdjustmentRequest(expenseId, request);

        if (!callerUserId.equals(request.getCreatedBy().trim())) {
            throw new AccessDeniedException(
                    "Authenticated user does not match adjustment creator");
        }

        List<ExpenseAdjustment> existingAdjustments =
                adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expenseId);

        long currentEffectiveAmount = calculateEffectiveAmount(expense, existingAdjustments);
        long resultingAmount = safeAdd(
                currentEffectiveAmount,
                request.getAmountDeltaMinor(),
                "Adjustment overflows resulting expense amount"
        );

        if (resultingAmount <= 0) {
            throw new IllegalArgumentException(
                    "Resulting expense amount must be positive");
        }

        validateResultingParticipantShares(expenseId, existingAdjustments, request.getShares());

        ExpenseAdjustment adjustment = new ExpenseAdjustment();
        adjustment.setExpenseId(expenseId);
        adjustment.setReason(request.getReason().trim());
        adjustment.setAmountDeltaMinor(request.getAmountDeltaMinor());
        adjustment.setCreatedBy(callerUserId);

        ExpenseAdjustment savedAdjustment = adjustmentRepository.save(adjustment);
        entityManager.flush();
        entityManager.refresh(savedAdjustment);

        List<ExpenseAdjustmentShare> savedShares = new ArrayList<>();
        List<Map<String, Object>> shareDeltaDetails = new ArrayList<>();

        for (ExpenseAdjustmentShareRequest shareRequest : request.getShares()) {
            ExpenseAdjustmentShare share = new ExpenseAdjustmentShare();
            share.setAdjustmentId(savedAdjustment.getId());
            share.setUserId(shareRequest.getUserId().trim());
            share.setShareDeltaMinor(shareRequest.getShareDeltaMinor());
            savedShares.add(adjustmentShareRepository.save(share));

            Map<String, Object> shareDetail = new LinkedHashMap<>();
            shareDetail.put("userId", share.getUserId());
            shareDetail.put("shareDeltaMinor", share.getShareDeltaMinor());
            shareDeltaDetails.add(shareDetail);
        }

        Map<String, Object> auditMetadata = new LinkedHashMap<>();
        auditMetadata.put("adjustmentId", savedAdjustment.getId());
        auditMetadata.put("groupId", expense.getGroupId());
        auditMetadata.put("amountDeltaMinor", savedAdjustment.getAmountDeltaMinor());
        auditMetadata.put("previousEffectiveAmountMinor", currentEffectiveAmount);
        auditMetadata.put("resultingAmountMinor", resultingAmount);
        auditMetadata.put("currency", expense.getCurrency());
        auditMetadata.put("shares", shareDeltaDetails);

        auditLogService.record(
                savedAdjustment.getCreatedBy(),
                "EXPENSE_ADJUSTED",
                expenseId,
                savedAdjustment.getReason(),
                auditMetadata
        );

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("adjustmentId", savedAdjustment.getId());
        eventPayload.put("expenseId", expenseId);
        eventPayload.put("groupId", expense.getGroupId());
        eventPayload.put("reason", savedAdjustment.getReason());
        eventPayload.put("amountDeltaMinor", savedAdjustment.getAmountDeltaMinor());
        eventPayload.put("resultingAmountMinor", resultingAmount);
        eventPayload.put("currency", expense.getCurrency());
        eventPayload.put("createdBy", savedAdjustment.getCreatedBy());
        eventPayload.put("createdAt", savedAdjustment.getCreatedAt());
        eventPayload.put("shares", shareDeltaDetails);

        outboxService.recordEvent(
                "EXPENSE_ADJUSTED",
                expenseId,
                eventPayload
        );

        return toAdjustmentResponse(savedAdjustment, savedShares);
    }

    @Transactional(readOnly = true)
    public List<ExpenseAdjustmentResponse> getAdjustmentsByExpense(UUID expenseId) {
        String callerUserId = authenticatedUserProvider.getCurrentUserId();
        Expense expense = findExpenseOrThrow(expenseId);
        groupMembershipClient.validateGroupAccess(expense.getGroupId(), callerUserId);

        List<ExpenseAdjustment> adjustments =
                adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expenseId);
        if (adjustments.isEmpty()) {
            return List.of();
        }

        List<UUID> adjustmentIds = adjustments.stream().map(ExpenseAdjustment::getId).toList();
        Map<UUID, List<ExpenseAdjustmentShare>> sharesByAdjustmentId =
                adjustmentShareRepository.findByAdjustmentIdIn(adjustmentIds).stream()
                        .collect(Collectors.groupingBy(ExpenseAdjustmentShare::getAdjustmentId));

        List<ExpenseAdjustmentResponse> responses = new ArrayList<>();
        for (ExpenseAdjustment adjustment : adjustments) {
            responses.add(toAdjustmentResponse(
                    adjustment,
                    sharesByAdjustmentId.getOrDefault(adjustment.getId(), List.of())
            ));
        }

        return responses;
    }

    private Expense findExpenseOrThrow(UUID expenseId) {
        return expenseRepository.findById(expenseId)
                .orElseThrow(() -> new NoSuchElementException("Expense not found"));
    }

    private long calculateEffectiveAmount(Expense expense) {
        List<ExpenseAdjustment> adjustments =
                adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expense.getId());

        return calculateEffectiveAmount(expense, adjustments);
    }

    private long calculateEffectiveAmount(
            Expense expense,
            List<ExpenseAdjustment> adjustments) {

        long total = expense.getAmountMinor();

        for (ExpenseAdjustment adjustment : adjustments) {
            total = safeAdd(
                    total,
                    adjustment.getAmountDeltaMinor(),
                    "Expense adjustment total overflows supported numeric limit"
            );
        }

        return total;
    }

    private void validateResultingParticipantShares(
            UUID expenseId,
            List<ExpenseAdjustment> existingAdjustments,
            List<ExpenseAdjustmentShareRequest> newShares) {

        Map<String, Long> effectiveSharesByUser = new HashMap<>();

        for (ExpenseShare share : shareRepository.findByExpenseId(expenseId)) {
            effectiveSharesByUser.put(share.getUserId(), share.getShareMinor());
        }

        if (!existingAdjustments.isEmpty()) {
            List<UUID> previousIds = existingAdjustments.stream()
                    .map(ExpenseAdjustment::getId)
                    .toList();
            for (ExpenseAdjustmentShare previousShare : adjustmentShareRepository.findByAdjustmentIdIn(previousIds)) {
                long updated = safeAdd(
                        effectiveSharesByUser.getOrDefault(previousShare.getUserId(), 0L),
                        previousShare.getShareDeltaMinor(),
                        "Participant share overflows supported numeric limit"
                );
                effectiveSharesByUser.put(previousShare.getUserId(), updated);
            }
        }

        for (ExpenseAdjustmentShareRequest shareRequest : newShares) {
            String userId = shareRequest.getUserId().trim();
            long currentShare = effectiveSharesByUser.getOrDefault(userId, 0L);
            long resultingShare = safeAdd(
                    currentShare,
                    shareRequest.getShareDeltaMinor(),
                    "Resulting share overflows supported numeric limit for user: " + userId
            );

            if (resultingShare < 0) {
                throw new IllegalArgumentException(
                        "Resulting share cannot be negative for user: " + userId);
            }
        }
    }

    private ExpenseResponse toResponse(Expense expense) {
        List<ExpenseAdjustment> adjustments =
                adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expense.getId());
        return toResponse(expense, adjustments);
    }

    private ExpenseResponse toResponse(
            Expense expense,
            List<ExpenseAdjustment> adjustments) {
        return new ExpenseResponse(
                expense.getId(),
                expense.getGroupId(),
                expense.getPayerUserId(),
                expense.getDescription(),
                expense.getAmountMinor(),
                calculateEffectiveAmount(expense, adjustments),
                expense.getCurrency(),
                expense.getStatus(),
                expense.getCreatedAt()
        );
    }

    private ExpenseAdjustmentResponse toAdjustmentResponse(
            ExpenseAdjustment adjustment,
            List<ExpenseAdjustmentShare> shares) {

        List<ExpenseAdjustmentShareResponse> shareResponses = shares.stream()
                .map(share -> new ExpenseAdjustmentShareResponse(
                        share.getUserId(),
                        share.getShareDeltaMinor()))
                .toList();

        return new ExpenseAdjustmentResponse(
                adjustment.getId(),
                adjustment.getExpenseId(),
                adjustment.getReason(),
                adjustment.getAmountDeltaMinor(),
                adjustment.getCreatedBy(),
                adjustment.getCreatedAt(),
                shareResponses
        );
    }

    private void validateAdjustmentRequest(
            UUID expenseId,
            CreateExpenseAdjustmentRequest request) {

        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }

        if (request.getReason() == null || request.getReason().isBlank()) {
            throw new IllegalArgumentException("Adjustment reason is required");
        }

        if (request.getReason().trim().length() > MAX_ADJUSTMENT_REASON_LENGTH) {
            throw new IllegalArgumentException(
                    "Adjustment reason must not exceed 500 characters");
        }

        normalizeRequiredId(
                request.getCreatedBy(),
                "Creator user ID is required",
                "Creator user ID must not exceed 100 characters"
        );

        if (request.getAmountDeltaMinor() == null
                || request.getAmountDeltaMinor() == 0) {
            throw new IllegalArgumentException(
                    "Adjustment amount must be non-zero");
        }

        if (request.getShares() == null || request.getShares().isEmpty()) {
            throw new IllegalArgumentException(
                    "At least one participant share change is required");
        }

        Set<String> originalParticipantIds = new HashSet<>();
        for (ExpenseParticipant participant : participantRepository.findByExpenseId(expenseId)) {
            originalParticipantIds.add(participant.getUserId());
        }

        Set<String> userIds = new HashSet<>();
        long shareDeltaSum = 0;

        for (ExpenseAdjustmentShareRequest share : request.getShares()) {
            if (share == null) {
                throw new IllegalArgumentException(
                        "Share entry cannot be null");
            }

            String participantUserId = normalizeRequiredId(
                    share.getUserId(),
                    "Participant user ID is required",
                    "Participant user ID must not exceed 100 characters"
            );

            if (!userIds.add(participantUserId)) {
                throw new IllegalArgumentException(
                        "Duplicate participant found in adjustment");
            }

            if (!originalParticipantIds.contains(participantUserId)) {
                throw new IllegalArgumentException(
                        "User is not a participant of the original expense: " + participantUserId);
            }

            if (share.getShareDeltaMinor() == null) {
                throw new IllegalArgumentException(
                        "Share change amount is required");
            }

            shareDeltaSum = safeAdd(
                    shareDeltaSum,
                    share.getShareDeltaMinor(),
                    "Participant share changes overflow supported numeric limit"
            );
        }

        if (shareDeltaSum != request.getAmountDeltaMinor()) {
            throw new IllegalArgumentException(
                    "Participant share changes must equal adjustment amount");
        }
    }

    private void validateRequest(
            String groupId,
            CreateExpenseRequest request) {

        normalizeRequiredId(
                groupId,
                "Group ID is required",
                "Group ID must not exceed 100 characters"
        );

        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }

        normalizeRequiredId(
                request.getPayerUserId(),
                "Payer user ID is required",
                "Payer user ID must not exceed 100 characters"
        );

        if (request.getDescription() == null
                || request.getDescription().isBlank()) {
            throw new IllegalArgumentException("Description is required");
        }

        if (request.getDescription().trim().length() > MAX_DESCRIPTION_LENGTH) {
            throw new IllegalArgumentException(
                    "Description must not exceed 255 characters");
        }

        if (request.getAmountMinor() == null
                || request.getAmountMinor() <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }

        if (request.getCurrency() == null
                || !request.getCurrency().trim().matches("[A-Za-z]{3}")) {
            throw new IllegalArgumentException("Currency must be a 3-letter code");
        }

        if (request.getSplitType() == null
                || request.getSplitType().isBlank()) {
            throw new IllegalArgumentException("Split type is required");
        }

        if (request.getShares() == null || request.getShares().isEmpty()) {
            throw new IllegalArgumentException("At least one share is required");
        }

        Set<String> userIds = new HashSet<>();

        for (ExpenseShareRequest share : request.getShares()) {
            if (share == null) {
                throw new IllegalArgumentException("Share entry cannot be null");
            }

            String participantUserId = normalizeRequiredId(
                    share.getUserId(),
                    "Participant user ID is required",
                    "Participant user ID must not exceed 100 characters"
            );

            if (!userIds.add(participantUserId)) {
                throw new IllegalArgumentException("Duplicate participant found");
            }
        }
    }

    private String normalizeRequiredId(
            String value,
            String requiredMessage,
            String tooLongMessage) {

        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(requiredMessage);
        }

        String trimmed = value.trim();
        if (trimmed.length() > MAX_ID_LENGTH) {
            throw new IllegalArgumentException(tooLongMessage);
        }

        return trimmed;
    }

    private long safeAdd(long a, long b, String overflowMessage) {
        try {
            return Math.addExact(a, b);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException(overflowMessage);
        }
    }
}