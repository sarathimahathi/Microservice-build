package com.circleup.admin_service.service;

import com.circleup.admin_service.dto.EnforcementExecutionResponse;
import com.circleup.admin_service.dto.ModerationTargetViewResponse;
import com.circleup.admin_service.entity.EnforcementExecutionStatus;
import com.circleup.admin_service.entity.ModerationAction;
import com.circleup.admin_service.entity.ModerationEnforcementExecution;
import com.circleup.admin_service.entity.Report;
import com.circleup.admin_service.entity.TargetType;
import com.circleup.admin_service.exception.EnforcementExecutionFailedException;
import com.circleup.admin_service.exception.EnforcementTargetUnavailableException;
import com.circleup.admin_service.exception.ReportNotFoundException;
import com.circleup.admin_service.grpc.AdminGrpcClientProperties;
import com.circleup.admin_service.grpc.ExpenseModerationGrpcClient;
import com.circleup.admin_service.grpc.GrpcRetryHelper;
import com.circleup.admin_service.grpc.MediaModerationGrpcClient;
import com.circleup.admin_service.repository.ModerationActionRepository;
import com.circleup.admin_service.repository.ModerationEnforcementExecutionRepository;
import com.circleup.admin_service.repository.ReportRepository;
import com.circleup.admin_service.security.ActorContext;
import com.circleup.admin_service.security.ActorIdentityResolver;
import com.circleup.expense.moderation.v1.ApplyExpenseModerationActionResponse;
import com.circleup.expense.moderation.v1.GetExpenseModerationViewResponse;
import com.circleup.media.moderation.v1.ApplyMediaModerationActionResponse;
import com.circleup.media.moderation.v1.GetMediaModerationViewResponse;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Coordinates synchronous internal gRPC inspection, moderation enforcement execution, and retryable
 * recovery across Expense Service and Media Service.
 */
@Service
public class ModerationEnforcementCoordinator {

    private final AdminGrpcClientProperties grpcProperties;
    private final ExpenseModerationGrpcClient expenseGrpcClient;
    private final MediaModerationGrpcClient mediaGrpcClient;
    private final ReportRepository reportRepository;
    private final ModerationActionRepository moderationActionRepository;
    private final ModerationEnforcementExecutionRepository executionRepository;
    private final ModerationDecisionPersistenceService persistenceService;
    private final ActorIdentityResolver actorIdentityResolver;

    public ModerationEnforcementCoordinator(
            AdminGrpcClientProperties grpcProperties,
            ExpenseModerationGrpcClient expenseGrpcClient,
            MediaModerationGrpcClient mediaGrpcClient,
            ReportRepository reportRepository,
            ModerationActionRepository moderationActionRepository,
            ModerationEnforcementExecutionRepository executionRepository,
            ModerationDecisionPersistenceService persistenceService,
            ActorIdentityResolver actorIdentityResolver
    ) {
        this.grpcProperties = grpcProperties;
        this.expenseGrpcClient = expenseGrpcClient;
        this.mediaGrpcClient = mediaGrpcClient;
        this.reportRepository = reportRepository;
        this.moderationActionRepository = moderationActionRepository;
        this.executionRepository = executionRepository;
        this.persistenceService = persistenceService;
        this.actorIdentityResolver = actorIdentityResolver;
    }

    public ModerationEnforcementExecution executePendingEnforcement(
            ModerationEnforcementExecution pendingExecution,
            ActorContext actor,
            String reason
    ) {
        UUID targetUuid;
        try {
            targetUuid = UUID.fromString(pendingExecution.getTargetId().trim());
        } catch (IllegalArgumentException ex) {
            persistenceService.markEnforcementFailed(
                    pendingExecution.getId(),
                    actor,
                    false,
                    "INVALID_TARGET_ID",
                    "Target identifier is not a valid UUID: " + pendingExecution.getTargetId(),
                    1
            );
            throw new EnforcementExecutionFailedException(
                    pendingExecution.getReportId(),
                    pendingExecution.getOperationId(),
                    "INVALID_TARGET_ID",
                    "Target identifier is not a valid UUID."
            );
        }

        if (pendingExecution.getTargetType() == TargetType.EXPENSE) {
            GrpcRetryHelper.GrpcCallResult<ApplyExpenseModerationActionResponse> result =
                    expenseGrpcClient.cancelExpense(
                            pendingExecution.getOperationId(),
                            pendingExecution.getReportId(),
                            targetUuid,
                            reason
                    );
            if (result.succeeded()) {
                return persistenceService.markEnforcementSucceeded(
                        pendingExecution.getId(),
                        actor,
                        result.response().getOutcome().name(),
                        result.attemptCount(),
                        true
                );
            }
            return handleGrpcFailure(pendingExecution, actor, result);
        }

        if (pendingExecution.getTargetType() == TargetType.MEDIA) {
            GrpcRetryHelper.GrpcCallResult<ApplyMediaModerationActionResponse> result =
                    mediaGrpcClient.removeMedia(
                            pendingExecution.getOperationId(),
                            pendingExecution.getReportId(),
                            targetUuid,
                            reason
                    );
            if (result.succeeded()) {
                return persistenceService.markEnforcementSucceeded(
                        pendingExecution.getId(),
                        actor,
                        result.response().getOutcome().name(),
                        result.attemptCount(),
                        true
                );
            }
            return handleGrpcFailure(pendingExecution, actor, result);
        }

        throw new IllegalArgumentException("Unsupported synchronous gRPC enforcement target type: " + pendingExecution.getTargetType());
    }

    public ModerationTargetViewResponse getTargetModerationView(UUID reportId) {
        if (!grpcProperties.isEnabled()) {
            throw new IllegalStateException("Synchronous gRPC moderation target inspection is disabled.");
        }
        Report report = reportRepository.findById(reportId)
                .orElseThrow(() -> new ReportNotFoundException(reportId));

        UUID targetUuid;
        try {
            targetUuid = UUID.fromString(report.getTargetId().trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Report targetId is not a valid UUID: " + report.getTargetId());
        }

        try {
            if (report.getTargetType() == TargetType.EXPENSE) {
                GetExpenseModerationViewResponse view = expenseGrpcClient.getExpenseModerationView(targetUuid);
                Map<String, Object> metadata = new LinkedHashMap<>();
                metadata.put("expenseId", view.getExpenseId());
                metadata.put("groupId", view.getGroupId());
                metadata.put("payerUserId", view.getPayerUserId());
                metadata.put("createdBy", view.getCreatedBy());
                metadata.put("description", view.getDescription());
                metadata.put("amountMinor", view.getAmountMinor());
                metadata.put("effectiveAmountMinor", view.getEffectiveAmountMinor());
                metadata.put("currency", view.getCurrency());
                metadata.put("status", view.getStatus());
                metadata.put("createdAt", view.getCreatedAt());
                metadata.put("adjustmentCount", view.getAdjustmentCount());
                List<Map<String, Object>> participants = view.getParticipantsList().stream()
                        .map(p -> {
                            Map<String, Object> item = new LinkedHashMap<>();
                            item.put("userId", p.getUserId());
                            item.put("role", p.getRole());
                            item.put("shareMinor", p.getShareMinor());
                            item.put("splitType", p.getSplitType());
                            return item;
                        })
                        .toList();
                metadata.put("participants", participants);
                return new ModerationTargetViewResponse(report.getId(), TargetType.EXPENSE, view.getExpenseId(), "expense-service", metadata);
            }

            if (report.getTargetType() == TargetType.MEDIA) {
                GetMediaModerationViewResponse view = mediaGrpcClient.getMediaModerationView(targetUuid);
                Map<String, Object> metadata = new LinkedHashMap<>();
                metadata.put("mediaId", view.getMediaId());
                metadata.put("groupId", view.getGroupId());
                metadata.put("uploadedBy", view.getUploadedBy());
                metadata.put("originalFilename", view.getOriginalFilename());
                metadata.put("contentType", view.getContentType());
                metadata.put("sizeBytes", view.getSizeBytes());
                metadata.put("width", view.getWidth());
                metadata.put("height", view.getHeight());
                metadata.put("caption", view.getCaption());
                metadata.put("status", view.getStatus());
                metadata.put("scanStatus", view.getScanStatus());
                metadata.put("createdAt", view.getCreatedAt());
                metadata.put("updatedAt", view.getUpdatedAt());
                metadata.put("deletedAt", view.getDeletedAt());
                metadata.put("thumbnailVariants", view.getThumbnailVariantsList());
                return new ModerationTargetViewResponse(report.getId(), TargetType.MEDIA, view.getMediaId(), "media-service", metadata);
            }
        } catch (StatusRuntimeException ex) {
            Status.Code code = ex.getStatus().getCode();
            if (GrpcRetryHelper.isTransientRetryable(code)) {
                throw new EnforcementTargetUnavailableException(
                        report.getId(),
                        null,
                        code.name(),
                        "Target service unavailable while inspecting report target."
                );
            }
            if (code == Status.Code.NOT_FOUND) {
                throw new EnforcementExecutionFailedException(
                        report.getId(),
                        null,
                        code.name(),
                        "Target resource no longer exists in target service."
                );
            }
            throw new EnforcementExecutionFailedException(
                    report.getId(),
                    null,
                    code.name(),
                    "Failed to retrieve target moderation metadata: " + ex.getStatus().getDescription()
            );
        }

        throw new IllegalArgumentException("Live gRPC target view is only supported for EXPENSE and MEDIA targets.");
    }

    public EnforcementExecutionResponse getExecutionStatus(UUID reportId) {
        if (!reportRepository.existsById(reportId)) {
            throw new ReportNotFoundException(reportId);
        }
        ModerationEnforcementExecution execution = executionRepository.findTopByReportIdOrderByCreatedAtDesc(reportId)
                .orElseThrow(() -> new IllegalStateException("No enforcement execution exists for report " + reportId));
        return toExecutionResponse(execution);
    }

    public EnforcementExecutionResponse retryEnforcement(UUID reportId) {
        if (!grpcProperties.isEnabled()) {
            throw new IllegalStateException("Synchronous gRPC moderation enforcement is disabled.");
        }
        ActorContext actor = actorIdentityResolver.requireAuthenticatedActor();
        if (!reportRepository.existsById(reportId)) {
            throw new ReportNotFoundException(reportId);
        }
        ModerationEnforcementExecution execution = executionRepository.findTopByReportIdOrderByCreatedAtDesc(reportId)
                .orElseThrow(() -> new IllegalStateException("No enforcement execution exists for report " + reportId));

        if (execution.getStatus() == EnforcementExecutionStatus.SUCCEEDED) {
            return toExecutionResponse(execution);
        }
        if (execution.getStatus() == EnforcementExecutionStatus.FAILED_TERMINAL
                || execution.getStatus() == EnforcementExecutionStatus.NOT_APPLICABLE) {
            throw new IllegalStateException("Enforcement execution is in non-retryable status: " + execution.getStatus());
        }

        ModerationAction action = moderationActionRepository.findById(execution.getModerationActionId())
                .orElseThrow(() -> new IllegalStateException("Missing moderation action " + execution.getModerationActionId()));

        ModerationEnforcementExecution updated = executePendingEnforcement(execution, actor, action.getDecisionSummary());
        return toExecutionResponse(updated);
    }

    private ModerationEnforcementExecution handleGrpcFailure(
            ModerationEnforcementExecution execution,
            ActorContext actor,
            GrpcRetryHelper.GrpcCallResult<?> result
    ) {
        String errorCode = result.errorCode() != null ? result.errorCode().name() : Status.Code.UNKNOWN.name();
        String errorMessage = result.errorMessage();
        persistenceService.markEnforcementFailed(
                execution.getId(),
                actor,
                result.retryableFailure(),
                errorCode,
                errorMessage,
                result.attemptCount()
        );
        if (result.retryableFailure()) {
            throw new EnforcementTargetUnavailableException(
                    execution.getReportId(),
                    execution.getOperationId(),
                    errorCode,
                    "Target service unavailable during moderation enforcement (" + errorCode
                            + "); decision and retryable operation " + execution.getOperationId() + " preserved."
            );
        }
        throw new EnforcementExecutionFailedException(
                execution.getReportId(),
                execution.getOperationId(),
                errorCode,
                "Target service rejected moderation enforcement (" + errorCode + "): " + errorMessage
        );
    }

    public static EnforcementExecutionResponse toExecutionResponse(ModerationEnforcementExecution execution) {
        return new EnforcementExecutionResponse(
                execution.getId(),
                execution.getReportId(),
                execution.getModerationActionId(),
                execution.getOperationId(),
                execution.getTargetType(),
                execution.getTargetId(),
                execution.getEnforcementInstruction(),
                execution.getTransport(),
                execution.getStatus(),
                execution.getTargetOutcome(),
                execution.getAttemptCount(),
                execution.getLastErrorCode(),
                execution.getLastErrorMessage(),
                execution.getCreatedAt(),
                execution.getUpdatedAt(),
                execution.getCompletedAt()
        );
    }
}
