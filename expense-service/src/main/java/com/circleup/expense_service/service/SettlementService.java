
package com.circleup.expense_service.service;

import jakarta.persistence.EntityManager;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.entity.Settlement;
import com.circleup.expense_service.repository.SettlementRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

@Service
public class SettlementService {
    private static final int MAX_ID_LENGTH = 100;

    private final EntityManager entityManager;
    private final SettlementRepository settlementRepository;
    private final AuditLogService auditLogService;
    private final OutboxService outboxService;
    private final IdempotencyService idempotencyService;

    public SettlementService(
            SettlementRepository settlementRepository,
            AuditLogService auditLogService,
            OutboxService outboxService,
            IdempotencyService idempotencyService,
            EntityManager entityManager) {

        this.settlementRepository = settlementRepository;
        this.auditLogService = auditLogService;
        this.outboxService = outboxService;
        this.idempotencyService = idempotencyService;
        this.entityManager = entityManager;
    }

    @Transactional
    public SettlementResponse createSettlement(
            String groupId,
            SettlementRequest request,
            String idempotencyKey) {

        return createSettlementInternal(groupId, request, idempotencyKey).body();
    }

    @Transactional
    public IdempotencyService.IdempotencyResult<SettlementResponse> createSettlementWithStatus(
            String groupId,
            SettlementRequest request,
            String idempotencyKey) {

        return createSettlementInternal(groupId, request, idempotencyKey);
    }

    private IdempotencyService.IdempotencyResult<SettlementResponse> createSettlementInternal(
            String groupId,
            SettlementRequest request,
            String idempotencyKey) {

        validateRequest(groupId, request);

        String normalizedGroupId = groupId.trim();
        String normalizedKey = idempotencyService.normalizeAndValidateKey(idempotencyKey);
        String scope = IdempotencyService.settlementScope(normalizedGroupId);
        String requestHash = idempotencyService.hashSettlementRequest(normalizedGroupId, request);

        Optional<IdempotencyService.IdempotencyResult<SettlementResponse>> replay =
                idempotencyService.findReplayAfterLock(
                        normalizedKey,
                        scope,
                        requestHash,
                        SettlementResponse.class
                );
        if (replay.isPresent()) {
            return replay.get();
        }

        String normalizedFromUserId = request.getFromUserId().trim();
        String normalizedToUserId = request.getToUserId().trim();
        String normalizedCurrency = request.getCurrency().trim().toUpperCase();

        Settlement settlement = new Settlement();

        settlement.setGroupId(normalizedGroupId);
        settlement.setFromUserId(normalizedFromUserId);
        settlement.setToUserId(normalizedToUserId);
        settlement.setAmountMinor(request.getAmountMinor());
        settlement.setCurrency(normalizedCurrency);
        settlement.setStatus("RECORDED");
        settlement.setCreatedBy(normalizedFromUserId);

        Settlement saved = settlementRepository.save(settlement);

        entityManager.flush();
        entityManager.refresh(saved);

        Map<String, Object> auditMetadata = new LinkedHashMap<>();
        auditMetadata.put("groupId", saved.getGroupId());
        auditMetadata.put("fromUserId", saved.getFromUserId());
        auditMetadata.put("toUserId", saved.getToUserId());
        auditMetadata.put("amountMinor", saved.getAmountMinor());
        auditMetadata.put("currency", saved.getCurrency());
        auditMetadata.put("status", saved.getStatus());

        auditLogService.record(
                saved.getCreatedBy(),
                "SETTLEMENT_RECORDED",
                saved.getId(),
                "Settlement recorded",
                auditMetadata
        );

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("settlementId", saved.getId());
        eventPayload.put("groupId", saved.getGroupId());
        eventPayload.put("fromUserId", saved.getFromUserId());
        eventPayload.put("toUserId", saved.getToUserId());
        eventPayload.put("amountMinor", saved.getAmountMinor());
        eventPayload.put("currency", saved.getCurrency());
        eventPayload.put("status", saved.getStatus());
        eventPayload.put("createdBy", saved.getCreatedBy());
        eventPayload.put("createdAt", saved.getCreatedAt());

        outboxService.recordEvent(
                "SETTLEMENT_RECORDED",
                saved.getId(),
                eventPayload
        );

        SettlementResponse response = toResponse(saved);

        return idempotencyService.saveResponse(
                normalizedKey,
                scope,
                requestHash,
                HttpStatus.CREATED.value(),
                response
        );
    }

    @Transactional(readOnly = true)
    public List<SettlementResponse> getSettlementsByGroup(String groupId) {
        String normalizedGroupId = normalizeRequiredId(
                groupId,
                "Group ID is required",
                "Group ID must not exceed 100 characters"
        );

        return settlementRepository
                .findByGroupIdOrderByCreatedAtDesc(normalizedGroupId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public SettlementResponse cancelSettlement(UUID settlementId) {

        Settlement settlement = settlementRepository.findById(settlementId)
                .orElseThrow(() ->
                        new NoSuchElementException("Settlement not found"));

        if ("CANCELLED".equals(settlement.getStatus())) {
            throw new IllegalStateException("Settlement is already cancelled");
        }

        if (!"RECORDED".equals(settlement.getStatus())) {
            throw new IllegalStateException(
                    "Only recorded settlements can be cancelled");
        }

        settlement.setStatus("CANCELLED");
        Settlement saved = settlementRepository.save(settlement);

        Map<String, Object> auditMetadata = new LinkedHashMap<>();
        auditMetadata.put("groupId", saved.getGroupId());
        auditMetadata.put("previousStatus", "RECORDED");
        auditMetadata.put("newStatus", saved.getStatus());
        auditMetadata.put("fromUserId", saved.getFromUserId());
        auditMetadata.put("toUserId", saved.getToUserId());
        auditMetadata.put("amountMinor", saved.getAmountMinor());
        auditMetadata.put("currency", saved.getCurrency());

        auditLogService.record(
                saved.getCreatedBy(),
                "SETTLEMENT_CANCELLED",
                saved.getId(),
                "Settlement cancelled",
                auditMetadata
        );

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("settlementId", saved.getId());
        eventPayload.put("groupId", saved.getGroupId());
        eventPayload.put("fromUserId", saved.getFromUserId());
        eventPayload.put("toUserId", saved.getToUserId());
        eventPayload.put("amountMinor", saved.getAmountMinor());
        eventPayload.put("currency", saved.getCurrency());
        eventPayload.put("status", saved.getStatus());

        outboxService.recordEvent(
                "SETTLEMENT_CANCELLED",
                saved.getId(),
                eventPayload
        );

        return toResponse(saved);
    }

    private void validateRequest(
            String groupId,
            SettlementRequest request) {

        normalizeRequiredId(
                groupId,
                "Group ID is required",
                "Group ID must not exceed 100 characters"
        );

        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }

        String fromUserId = normalizeRequiredId(
                request.getFromUserId(),
                "Sender user ID is required",
                "Sender user ID must not exceed 100 characters"
        );

        String toUserId = normalizeRequiredId(
                request.getToUserId(),
                "Receiver user ID is required",
                "Receiver user ID must not exceed 100 characters"
        );

        if (fromUserId.equals(toUserId)) {
            throw new IllegalArgumentException(
                    "Sender and receiver cannot be the same user");
        }

        if (request.getAmountMinor() == null
                || request.getAmountMinor() <= 0) {
            throw new IllegalArgumentException(
                    "Settlement amount must be positive");
        }

        if (request.getCurrency() == null
                || !request.getCurrency().trim().matches("[A-Za-z]{3}")) {
            throw new IllegalArgumentException(
                    "Currency must be a 3-letter code");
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

    private SettlementResponse toResponse(Settlement settlement) {

        return new SettlementResponse(
                settlement.getId(),
                settlement.getGroupId(),
                settlement.getFromUserId(),
                settlement.getToUserId(),
                settlement.getAmountMinor(),
                settlement.getCurrency(),
                settlement.getStatus(),
                settlement.getCreatedAt()
        );
    }
}
