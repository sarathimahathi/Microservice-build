package com.circleup.expense_service.grpc;

import com.circleup.expense.moderation.v1.ApplyExpenseModerationActionRequest;
import com.circleup.expense.moderation.v1.ApplyExpenseModerationActionResponse;
import com.circleup.expense.moderation.v1.ExpenseModerationActionType;
import com.circleup.expense.moderation.v1.ExpenseModerationOutcome;
import com.circleup.expense.moderation.v1.ExpenseModerationParticipant;
import com.circleup.expense.moderation.v1.GetExpenseModerationViewResponse;
import com.circleup.expense_service.entity.Expense;
import com.circleup.expense_service.entity.ExpenseAdjustment;
import com.circleup.expense_service.entity.ExpenseParticipant;
import com.circleup.expense_service.entity.ExpenseShare;
import com.circleup.expense_service.repository.ExpenseAdjustmentRepository;
import com.circleup.expense_service.repository.ExpenseParticipantRepository;
import com.circleup.expense_service.repository.ExpenseRepository;
import com.circleup.expense_service.repository.ExpenseShareRepository;
import com.circleup.expense_service.service.AuditLogService;
import com.circleup.expense_service.service.IdempotencyService;
import com.circleup.expense_service.service.OutboxService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Executes Expense moderation views and idempotent, financial-history-preserving moderation actions
 * under PostgreSQL transactional and advisory-lock boundaries.
 */
@Service
public class ExpenseModerationDomainService {

    public static final String ACTION_MODERATED_CANCELLED = "EXPENSE_MODERATED_CANCELLED";
    public static final String ACTION_MODERATION_NOOP = "EXPENSE_MODERATION_NOOP";
    private static final int MAX_REASON_LENGTH = 500;

    private final ExpenseRepository expenseRepository;
    private final ExpenseParticipantRepository participantRepository;
    private final ExpenseShareRepository shareRepository;
    private final ExpenseAdjustmentRepository adjustmentRepository;
    private final IdempotencyService idempotencyService;
    private final AuditLogService auditLogService;
    private final OutboxService outboxService;
    private final ObjectMapper objectMapper;

    public ExpenseModerationDomainService(
            ExpenseRepository expenseRepository,
            ExpenseParticipantRepository participantRepository,
            ExpenseShareRepository shareRepository,
            ExpenseAdjustmentRepository adjustmentRepository,
            IdempotencyService idempotencyService,
            AuditLogService auditLogService,
            OutboxService outboxService,
            ObjectMapper objectMapper
    ) {
        this.expenseRepository = expenseRepository;
        this.participantRepository = participantRepository;
        this.shareRepository = shareRepository;
        this.adjustmentRepository = adjustmentRepository;
        this.idempotencyService = idempotencyService;
        this.auditLogService = auditLogService;
        this.outboxService = outboxService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public GetExpenseModerationViewResponse getModerationView(String rawExpenseId) {
        UUID expenseId = parseRequiredUuid(rawExpenseId, "expense_id");
        Expense expense = expenseRepository.findById(expenseId)
                .orElseThrow(() -> new NoSuchElementException("Expense not found"));

        List<ExpenseAdjustment> adjustments = adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(expenseId);
        long effectiveAmountMinor = calculateEffectiveAmount(expense, adjustments);

        List<ExpenseParticipant> participants = participantRepository.findByExpenseId(expenseId);
        Map<String, ExpenseShare> shareByUserId = shareRepository.findByExpenseId(expenseId)
                .stream()
                .collect(Collectors.toMap(ExpenseShare::getUserId, s -> s, (a, b) -> a));

        GetExpenseModerationViewResponse.Builder builder = GetExpenseModerationViewResponse.newBuilder()
                .setExpenseId(expense.getId().toString())
                .setGroupId(expense.getGroupId())
                .setPayerUserId(expense.getPayerUserId())
                .setCreatedBy(expense.getCreatedBy())
                .setDescription(expense.getDescription())
                .setAmountMinor(expense.getAmountMinor())
                .setEffectiveAmountMinor(effectiveAmountMinor)
                .setCurrency(expense.getCurrency())
                .setStatus(expense.getStatus())
                .setCreatedAt(expense.getCreatedAt() != null ? expense.getCreatedAt().toString() : "")
                .setAdjustmentCount(adjustments.size());

        for (ExpenseParticipant participant : participants) {
            ExpenseShare share = shareByUserId.get(participant.getUserId());
            builder.addParticipants(ExpenseModerationParticipant.newBuilder()
                    .setUserId(participant.getUserId())
                    .setRole(participant.getRole())
                    .setShareMinor(share != null ? share.getShareMinor() : 0L)
                    .setSplitType(share != null && share.getSplitType() != null ? share.getSplitType() : "")
                    .build());
        }
        return builder.build();
    }

    @Transactional
    public ApplyExpenseModerationActionResponse applyModerationAction(
            ApplyExpenseModerationActionRequest request,
            String verifiedActorUserId
    ) {
        if (request == null) {
            throw new IllegalArgumentException("Request must not be null");
        }
        if (verifiedActorUserId == null || verifiedActorUserId.isBlank()) {
            throw new SecurityException("Authenticated actor identity is required");
        }

        String operationId = idempotencyService.normalizeAndValidateKey(request.getOperationId());
        UUID reportId = parseRequiredUuid(request.getReportId(), "report_id");
        UUID expenseId = parseRequiredUuid(request.getExpenseId(), "expense_id");
        String reason = validateReason(request.getReason());

        ExpenseModerationActionType actionType = request.getActionType();
        if (actionType == ExpenseModerationActionType.HARD_DELETE_EXPENSE) {
            throw new UnsupportedModerationActionException(
                    "Hard-deleting expenses is not supported because financial history must remain auditable; use CANCEL_EXPENSE"
            );
        }
        if (actionType != ExpenseModerationActionType.CANCEL_EXPENSE) {
            throw new IllegalArgumentException("Unsupported or unspecified ExpenseModerationActionType: " + actionType);
        }

        String scope = "GRPC_MOD_EXPENSE";
        String requestHash = hashActionRequest(reportId, expenseId, actionType, reason);

        Optional<IdempotencyService.IdempotencyResult<CachedModerationResult>> replay =
                idempotencyService.findReplayAfterLock(
                        operationId,
                        scope,
                        requestHash,
                        CachedModerationResult.class
                );
        if (replay.isPresent()) {
            return toProtoResponse(replay.get().body(), true);
        }

        Expense expense = expenseRepository.findByIdForUpdate(expenseId)
                .orElseThrow(() -> new NoSuchElementException("Expense not found"));

        String previousStatus = expense.getStatus();
        Instant now = Instant.now();

        CachedModerationResult result;
        if ("CANCELLED".equals(previousStatus)) {
            Map<String, Object> noopAudit = new LinkedHashMap<>();
            noopAudit.put("groupId", expense.getGroupId());
            noopAudit.put("reportId", reportId.toString());
            noopAudit.put("operationId", operationId);
            noopAudit.put("previousStatus", previousStatus);
            noopAudit.put("currentStatus", previousStatus);
            noopAudit.put("outcome", ExpenseModerationOutcome.ALREADY_CANCELLED.name());

            auditLogService.record(
                    verifiedActorUserId.trim(),
                    ACTION_MODERATION_NOOP,
                    expense.getId(),
                    reason,
                    noopAudit
            );

            result = new CachedModerationResult(
                    operationId,
                    expense.getId().toString(),
                    expense.getGroupId(),
                    previousStatus,
                    previousStatus,
                    ExpenseModerationOutcome.ALREADY_CANCELLED.name(),
                    now.toString(),
                    ""
            );
        } else {
            expense.setStatus("CANCELLED");
            Expense savedExpense = expenseRepository.saveAndFlush(expense);
            List<ExpenseAdjustment> adjustments = adjustmentRepository.findByExpenseIdOrderByCreatedAtDesc(savedExpense.getId());
            long effectiveAmountMinor = calculateEffectiveAmount(savedExpense, adjustments);

            Map<String, Object> auditMetadata = new LinkedHashMap<>();
            auditMetadata.put("groupId", savedExpense.getGroupId());
            auditMetadata.put("reportId", reportId.toString());
            auditMetadata.put("operationId", operationId);
            auditMetadata.put("previousStatus", previousStatus);
            auditMetadata.put("newStatus", savedExpense.getStatus());
            auditMetadata.put("amountMinor", savedExpense.getAmountMinor());
            auditMetadata.put("effectiveAmountMinor", effectiveAmountMinor);
            auditMetadata.put("currency", savedExpense.getCurrency());
            auditMetadata.put("source", "ADMIN_MODERATION_GRPC");

            auditLogService.record(
                    verifiedActorUserId.trim(),
                    ACTION_MODERATED_CANCELLED,
                    savedExpense.getId(),
                    reason,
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
            outboxService.recordEvent("EXPENSE_CANCELLED", savedExpense.getId(), eventPayload);

            result = new CachedModerationResult(
                    operationId,
                    savedExpense.getId().toString(),
                    savedExpense.getGroupId(),
                    previousStatus,
                    savedExpense.getStatus(),
                    ExpenseModerationOutcome.CANCELLED.name(),
                    now.toString(),
                    "EXPENSE_CANCELLED"
            );
        }

        idempotencyService.saveResponse(operationId, scope, requestHash, 200, result);
        return toProtoResponse(result, false);
    }

    private static ApplyExpenseModerationActionResponse toProtoResponse(
            CachedModerationResult cached,
            boolean idempotentReplay
    ) {
        return ApplyExpenseModerationActionResponse.newBuilder()
                .setOperationId(cached.operationId())
                .setExpenseId(cached.expenseId())
                .setGroupId(cached.groupId())
                .setPreviousStatus(cached.previousStatus())
                .setCurrentStatus(cached.currentStatus())
                .setOutcome(ExpenseModerationOutcome.valueOf(cached.outcome()))
                .setIdempotentReplay(idempotentReplay)
                .setProcessedAt(cached.processedAt())
                .setOutboxEventType(cached.outboxEventType())
                .build();
    }

    private long calculateEffectiveAmount(Expense expense, List<ExpenseAdjustment> adjustments) {
        long total = expense.getAmountMinor();
        for (ExpenseAdjustment adjustment : adjustments) {
            total = Math.addExact(total, adjustment.getAmountDeltaMinor());
        }
        return total;
    }

    private String hashActionRequest(
            UUID reportId,
            UUID expenseId,
            ExpenseModerationActionType actionType,
            String reason
    ) {
        Map<String, Object> canonical = new TreeMap<>();
        canonical.put("actionType", actionType.name());
        canonical.put("expenseId", expenseId.toString());
        canonical.put("reason", reason);
        canonical.put("reportId", reportId.toString());
        String canonicalJson = objectMapper.writeValueAsString(canonical);
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(canonicalJson.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static UUID parseRequiredUuid(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(fieldName + " is required");
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(fieldName + " must be a valid UUID", ex);
        }
    }

    private static String validateReason(String rawReason) {
        if (rawReason == null || rawReason.isBlank()) {
            throw new IllegalArgumentException("reason is required");
        }
        String trimmed = rawReason.trim();
        if (trimmed.length() < 3) {
            throw new IllegalArgumentException("reason must contain at least 3 characters");
        }
        if (trimmed.length() > MAX_REASON_LENGTH) {
            throw new IllegalArgumentException("reason must not exceed " + MAX_REASON_LENGTH + " characters");
        }
        return trimmed;
    }

    public static class UnsupportedModerationActionException extends RuntimeException {
        public UnsupportedModerationActionException(String message) {
            super(message);
        }
    }

    public record CachedModerationResult(
            String operationId,
            String expenseId,
            String groupId,
            String previousStatus,
            String currentStatus,
            String outcome,
            String processedAt,
            String outboxEventType
    ) {
    }
}
