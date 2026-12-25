
package com.circleup.expense_service.service;

import com.circleup.expense_service.client.GroupMembershipClient;
import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.entity.Settlement;
import com.circleup.expense_service.repository.SettlementRepository;
import com.circleup.expense_service.security.AuthenticatedUserProvider;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class SettlementService {
    private static final int MAX_ID_LENGTH = 100;

    private final EntityManager entityManager;
    private final SettlementRepository settlementRepository;
    private final BalanceService balanceService;
    private final AuditLogService auditLogService;
    private final OutboxService outboxService;
    private final IdempotencyService idempotencyService;
    private final AuthenticatedUserProvider authenticatedUserProvider;
    private final GroupMembershipClient groupMembershipClient;
    private final long duplicateWindowSeconds;

    public SettlementService(
            SettlementRepository settlementRepository,
            BalanceService balanceService,
            AuditLogService auditLogService,
            OutboxService outboxService,
            IdempotencyService idempotencyService,
            AuthenticatedUserProvider authenticatedUserProvider,
            GroupMembershipClient groupMembershipClient,
            EntityManager entityManager,
            @Value("${circleup.settlement.duplicate-window-seconds:60}")
            long duplicateWindowSeconds) {

        this.settlementRepository = settlementRepository;
        this.balanceService = balanceService;
        this.auditLogService = auditLogService;
        this.outboxService = outboxService;
        this.idempotencyService = idempotencyService;
        this.authenticatedUserProvider = authenticatedUserProvider;
        this.groupMembershipClient = groupMembershipClient;
        this.entityManager = entityManager;
        this.duplicateWindowSeconds = duplicateWindowSeconds;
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
        String callerUserId = authenticatedUserProvider.getCurrentUserId();
        String normalizedFromUserId = request.getFromUserId().trim();
        String normalizedToUserId = request.getToUserId().trim();

        Set<String> memberIds = new HashSet<>();
        memberIds.add(callerUserId);
        memberIds.add(normalizedFromUserId);
        memberIds.add(normalizedToUserId);
        groupMembershipClient.validateGroupMembers(
                normalizedGroupId,
                callerUserId,
                memberIds
        );

        if (!callerUserId.equals(normalizedFromUserId)) {
            throw new AccessDeniedException(
                    "Authenticated user must match settlement sender");
        }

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

        String normalizedCurrency = request.getCurrency().trim().toUpperCase();

        // Serialize settlement creation/cancellation per group against concurrent over-settlement races.
        settlementRepository.acquireGroupSettlementLock(normalizedGroupId);

        if (duplicateWindowSeconds > 0
                && settlementRepository.existsByGroupIdAndFromUserIdAndToUserIdAndAmountMinorAndCurrencyAndStatusAndCreatedAtAfter(
                        normalizedGroupId,
                        normalizedFromUserId,
                        normalizedToUserId,
                        request.getAmountMinor(),
                        normalizedCurrency,
                        "RECORDED",
                        Instant.now().minusSeconds(duplicateWindowSeconds))) {
            throw new IllegalStateException(
                    "Duplicate settlement detected within cooldown window; retry later or reuse the original Idempotency-Key");
        }

        validateOutstandingBalances(
                normalizedGroupId,
                normalizedFromUserId,
                normalizedToUserId,
                normalizedCurrency,
                request.getAmountMinor()
        );

        Settlement settlement = new Settlement();

        settlement.setGroupId(normalizedGroupId);
        settlement.setFromUserId(normalizedFromUserId);
        settlement.setToUserId(normalizedToUserId);
        settlement.setAmountMinor(request.getAmountMinor());
        settlement.setCurrency(normalizedCurrency);
        settlement.setStatus("RECORDED");
        settlement.setCreatedBy(callerUserId);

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
        String callerUserId = authenticatedUserProvider.getCurrentUserId();
        groupMembershipClient.validateGroupAccess(normalizedGroupId, callerUserId);

        return settlementRepository
                .findByGroupIdOrderByCreatedAtDesc(normalizedGroupId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public SettlementResponse cancelSettlement(UUID settlementId) {
        String callerUserId = authenticatedUserProvider.getCurrentUserId();
        Settlement settlement = settlementRepository.findById(settlementId)
                .orElseThrow(() ->
                        new NoSuchElementException("Settlement not found"));

        groupMembershipClient.validateGroupAccess(settlement.getGroupId(), callerUserId);

        boolean participantOrCreator = callerUserId.equals(settlement.getCreatedBy())
                || callerUserId.equals(settlement.getFromUserId())
                || callerUserId.equals(settlement.getToUserId());
        if (!participantOrCreator) {
            throw new AccessDeniedException(
                    "Only settlement participants can cancel this settlement");
        }

        settlementRepository.acquireGroupSettlementLock(settlement.getGroupId());
        entityManager.refresh(settlement);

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
                callerUserId,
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

    private void validateOutstandingBalances(
            String normalizedGroupId,
            String normalizedFromUserId,
            String normalizedToUserId,
            String normalizedCurrency,
            long amountMinor) {

        List<BalanceResponse> balances = balanceService.calculateBalancesInternal(normalizedGroupId);

        long senderNet = 0L;
        long receiverNet = 0L;
        for (BalanceResponse balance : balances) {
            if (!normalizedCurrency.equals(balance.getCurrency())) {
                continue;
            }
            if (normalizedFromUserId.equals(balance.getUserId())) {
                senderNet = balance.getNetBalanceMinor();
            } else if (normalizedToUserId.equals(balance.getUserId())) {
                receiverNet = balance.getNetBalanceMinor();
            }
        }

        if (senderNet >= 0L) {
            throw new IllegalArgumentException(
                    "Settlement sender does not owe any balance in this currency");
        }

        if (-amountMinor < senderNet) {
            throw new IllegalArgumentException(
                    "Settlement amount exceeds sender's outstanding balance in this currency");
        }

        if (receiverNet <= 0L) {
            throw new IllegalArgumentException(
                    "Settlement receiver is not owed money in this currency");
        }

        if (amountMinor > receiverNet) {
            throw new IllegalArgumentException(
                    "Settlement amount exceeds amount owed to receiver in this currency");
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
