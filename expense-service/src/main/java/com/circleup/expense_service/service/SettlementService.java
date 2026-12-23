
package com.circleup.expense_service.service;

import jakarta.persistence.EntityManager;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.entity.Settlement;
import com.circleup.expense_service.repository.SettlementRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

@Service
public class SettlementService {
    private final EntityManager entityManager;
    private final SettlementRepository settlementRepository;
    private final AuditLogService auditLogService;
    private final OutboxService outboxService;

    public SettlementService(
            SettlementRepository settlementRepository,
            AuditLogService auditLogService,
            OutboxService outboxService,
            EntityManager entityManager) {

        this.settlementRepository = settlementRepository;
        this.auditLogService = auditLogService;
        this.outboxService = outboxService;
        this.entityManager = entityManager;
    }

    @Transactional
    public SettlementResponse createSettlement(
            String groupId,
            SettlementRequest request) {

        validateRequest(groupId, request);

        Settlement settlement = new Settlement();

        settlement.setGroupId(groupId);
        settlement.setFromUserId(request.getFromUserId());
        settlement.setToUserId(request.getToUserId());
        settlement.setAmountMinor(request.getAmountMinor());
        settlement.setCurrency(request.getCurrency().toUpperCase());
        settlement.setStatus("RECORDED");
        settlement.setCreatedBy(request.getFromUserId());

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

        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<SettlementResponse> getSettlementsByGroup(String groupId) {

        if (groupId == null || groupId.isBlank()) {
            throw new IllegalArgumentException("Group ID is required");
        }

        return settlementRepository
                .findByGroupIdOrderByCreatedAtDesc(groupId)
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

        if (groupId == null || groupId.isBlank()) {
            throw new IllegalArgumentException("Group ID is required");
        }

        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }

        if (request.getFromUserId() == null
                || request.getFromUserId().isBlank()) {
            throw new IllegalArgumentException("Sender user ID is required");
        }

        if (request.getToUserId() == null
                || request.getToUserId().isBlank()) {
            throw new IllegalArgumentException("Receiver user ID is required");
        }

        if (request.getFromUserId().equals(request.getToUserId())) {
            throw new IllegalArgumentException(
                    "Sender and receiver cannot be the same user");
        }

        if (request.getAmountMinor() == null
                || request.getAmountMinor() <= 0) {
            throw new IllegalArgumentException(
                    "Settlement amount must be positive");
        }

        if (request.getCurrency() == null
                || !request.getCurrency().matches("[A-Za-z]{3}")) {
            throw new IllegalArgumentException(
                    "Currency must be a 3-letter code");
        }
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
