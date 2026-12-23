package com.circleup.expense_service.service;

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
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

@Service
public class ExpenseService {
    private final EntityManager entityManager;
    private final ExpenseRepository expenseRepository;
    private final ExpenseParticipantRepository participantRepository;
    private final ExpenseShareRepository shareRepository;
    private final ExpenseAdjustmentRepository adjustmentRepository;
    private final ExpenseAdjustmentShareRepository adjustmentShareRepository;
    private final SplitCalculationService splitCalculationService;
    private final AuditLogService auditLogService;
    private final OutboxService outboxService;

    public ExpenseService(
            ExpenseRepository expenseRepository,
            ExpenseParticipantRepository participantRepository,
            ExpenseShareRepository shareRepository,
            ExpenseAdjustmentRepository adjustmentRepository,
            ExpenseAdjustmentShareRepository adjustmentShareRepository,
            SplitCalculationService splitCalculationService,
            AuditLogService auditLogService,
            OutboxService outboxService,
            EntityManager entityManager) {

        this.expenseRepository = expenseRepository;
        this.participantRepository = participantRepository;
        this.shareRepository = shareRepository;
        this.adjustmentRepository = adjustmentRepository;
        this.adjustmentShareRepository = adjustmentShareRepository;
        this.splitCalculationService = splitCalculationService;
        this.auditLogService = auditLogService;
        this.outboxService = outboxService;
        this.entityManager = entityManager;
    }

    @Transactional
    public ExpenseResponse createExpense(
            String groupId,
            CreateExpenseRequest request) {

        validateRequest(groupId, request);

        List<ExpenseShareRequest> calculatedShares =
                splitCalculationService.calculateSplits(
                        request.getAmountMinor(),
                        request.getSplitType(),
                        request.getShares()
                );

        Expense expense = new Expense();
        expense.setGroupId(groupId);
        expense.setPayerUserId(request.getPayerUserId());
        expense.setDescription(request.getDescription());
        expense.setAmountMinor(request.getAmountMinor());
        expense.setCurrency(request.getCurrency().toUpperCase());
        expense.setCreatedBy(request.getPayerUserId());
        expense.setStatus("ACTIVE");

        Expense savedExpense = expenseRepository.save(expense);

        Set<String> participantIds = new HashSet<>();
        List<Map<String, Object>> shareDetails = new ArrayList<>();

        for (ExpenseShareRequest shareRequest : calculatedShares) {

            ExpenseShare share = new ExpenseShare();
            share.setExpenseId(savedExpense.getId());
            share.setUserId(shareRequest.getUserId());
            share.setShareMinor(shareRequest.getShareMinor());
            share.setSplitType(request.getSplitType().toUpperCase());
            share.setPercentageBasisPoints(
                    shareRequest.getPercentageBasisPoints()
            );

            shareRepository.save(share);

            Map<String, Object> shareDetail = new LinkedHashMap<>();
            shareDetail.put("userId", shareRequest.getUserId());
            shareDetail.put("shareMinor", shareRequest.getShareMinor());
            shareDetails.add(shareDetail);

            ExpenseParticipant participant = new ExpenseParticipant();
            participant.setExpenseId(savedExpense.getId());
            participant.setUserId(shareRequest.getUserId());
            participant.setRole(
                    shareRequest.getUserId().equals(request.getPayerUserId())
                            ? "PAYER"
                            : "PARTICIPANT"
            );

            participantRepository.save(participant);
            participantIds.add(shareRequest.getUserId());
        }

        if (!participantIds.contains(request.getPayerUserId())) {
            ExpenseParticipant payer = new ExpenseParticipant();
            payer.setExpenseId(savedExpense.getId());
            payer.setUserId(request.getPayerUserId());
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
        auditMetadata.put("splitType", request.getSplitType().toUpperCase());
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

        return new ExpenseResponse(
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
    }

    @Transactional(readOnly = true)
    public List<ExpenseResponse> getExpensesByGroup(String groupId) {

        return expenseRepository
                .findByGroupIdOrderByCreatedAtDesc(groupId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public ExpenseResponse getExpenseById(UUID expenseId) {

        Expense expense = findExpenseOrThrow(expenseId);
        return toResponse(expense);
    }

    @Transactional
    public ExpenseResponse cancelExpense(UUID expenseId) {

        Expense expense = findExpenseOrThrow(expenseId);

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
                savedExpense.getCreatedBy(),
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

        Expense expense = findExpenseOrThrow(expenseId);

        if (!"ACTIVE".equals(expense.getStatus())) {
            throw new IllegalStateException("Only active expenses can be adjusted");
        }

        validateAdjustmentRequest(expenseId, request);

        List<ExpenseAdjustment> existingAdjustments =
                adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expenseId);

        long currentEffectiveAmount = calculateEffectiveAmount(expense, existingAdjustments);
        long resultingAmount = Math.addExact(
                currentEffectiveAmount,
                request.getAmountDeltaMinor()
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
        adjustment.setCreatedBy(request.getCreatedBy().trim());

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

        if (!expenseRepository.existsById(expenseId)) {
            throw new NoSuchElementException("Expense not found");
        }

        List<ExpenseAdjustment> adjustments =
                adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expenseId);

        List<ExpenseAdjustmentResponse> responses = new ArrayList<>();

        for (ExpenseAdjustment adjustment : adjustments) {
            List<ExpenseAdjustmentShare> shares =
                    adjustmentShareRepository.findByAdjustmentId(adjustment.getId());
            responses.add(toAdjustmentResponse(adjustment, shares));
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
            total = Math.addExact(total, adjustment.getAmountDeltaMinor());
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

        for (ExpenseAdjustment previousAdjustment : existingAdjustments) {
            List<ExpenseAdjustmentShare> previousShares =
                    adjustmentShareRepository.findByAdjustmentId(previousAdjustment.getId());

            for (ExpenseAdjustmentShare previousShare : previousShares) {
                effectiveSharesByUser.merge(
                        previousShare.getUserId(),
                        previousShare.getShareDeltaMinor(),
                        Math::addExact
                );
            }
        }

        for (ExpenseAdjustmentShareRequest shareRequest : newShares) {
            String userId = shareRequest.getUserId().trim();
            long currentShare = effectiveSharesByUser.getOrDefault(userId, 0L);
            long resultingShare = Math.addExact(currentShare, shareRequest.getShareDeltaMinor());

            if (resultingShare < 0) {
                throw new IllegalArgumentException(
                        "Resulting share cannot be negative for user: " + userId);
            }
        }
    }

    private ExpenseResponse toResponse(Expense expense) {
        return new ExpenseResponse(
                expense.getId(),
                expense.getGroupId(),
                expense.getPayerUserId(),
                expense.getDescription(),
                expense.getAmountMinor(),
                calculateEffectiveAmount(expense),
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

        if (request.getCreatedBy() == null || request.getCreatedBy().isBlank()) {
            throw new IllegalArgumentException("Creator user ID is required");
        }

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
            if (share.getUserId() == null || share.getUserId().isBlank()) {
                throw new IllegalArgumentException(
                        "Participant user ID is required");
            }

            String participantUserId = share.getUserId().trim();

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

            shareDeltaSum = Math.addExact(
                    shareDeltaSum,
                    share.getShareDeltaMinor());
        }

        if (shareDeltaSum != request.getAmountDeltaMinor()) {
            throw new IllegalArgumentException(
                    "Participant share changes must equal adjustment amount");
        }
    }

    private void validateRequest(
            String groupId,
            CreateExpenseRequest request) {

        if (groupId == null || groupId.isBlank()) {
            throw new IllegalArgumentException("Group ID is required");
        }

        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }

        if (request.getPayerUserId() == null
                || request.getPayerUserId().isBlank()) {
            throw new IllegalArgumentException("Payer user ID is required");
        }

        if (request.getDescription() == null
                || request.getDescription().isBlank()) {
            throw new IllegalArgumentException("Description is required");
        }

        if (request.getAmountMinor() == null
                || request.getAmountMinor() <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }

        if (request.getCurrency() == null
                || !request.getCurrency().matches("[A-Za-z]{3}")) {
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

            if (share.getUserId() == null || share.getUserId().isBlank()) {
                throw new IllegalArgumentException("Participant user ID is required");
            }

            if (!userIds.add(share.getUserId())) {
                throw new IllegalArgumentException("Duplicate participant found");
            }
        }
    }
}