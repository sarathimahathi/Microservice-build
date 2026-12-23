package com.circleup.expense_service.service;
import jakarta.persistence.EntityManager;
import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.entity.Expense;
import com.circleup.expense_service.entity.ExpenseParticipant;
import com.circleup.expense_service.entity.ExpenseShare;
import com.circleup.expense_service.repository.ExpenseParticipantRepository;
import com.circleup.expense_service.repository.ExpenseRepository;
import com.circleup.expense_service.repository.ExpenseShareRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class ExpenseService {
    private final EntityManager entityManager;
    private final ExpenseRepository expenseRepository;
    private final ExpenseParticipantRepository participantRepository;
    private final ExpenseShareRepository shareRepository;
    private final SplitCalculationService splitCalculationService;

    public ExpenseService(
            ExpenseRepository expenseRepository,
            ExpenseParticipantRepository participantRepository,
            ExpenseShareRepository shareRepository,
            SplitCalculationService splitCalculationService,
            EntityManager entityManager) {

        this.expenseRepository = expenseRepository;
        this.participantRepository = participantRepository;
        this.shareRepository = shareRepository;
        this.splitCalculationService = splitCalculationService;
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
        return new ExpenseResponse(
                savedExpense.getId(),
                savedExpense.getGroupId(),
                savedExpense.getPayerUserId(),
                savedExpense.getDescription(),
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
                .map(expense -> new ExpenseResponse(
                        expense.getId(),
                        expense.getGroupId(),
                        expense.getPayerUserId(),
                        expense.getDescription(),
                        expense.getAmountMinor(),
                        expense.getCurrency(),
                        expense.getStatus(),
                        expense.getCreatedAt()
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public ExpenseResponse getExpenseById(UUID expenseId) {

        Expense expense = expenseRepository.findById(expenseId)
                .orElseThrow(() ->
                        new java.util.NoSuchElementException("Expense not found"));

        return new ExpenseResponse(
                expense.getId(),
                expense.getGroupId(),
                expense.getPayerUserId(),
                expense.getDescription(),
                expense.getAmountMinor(),
                expense.getCurrency(),
                expense.getStatus(),
                expense.getCreatedAt()
        );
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