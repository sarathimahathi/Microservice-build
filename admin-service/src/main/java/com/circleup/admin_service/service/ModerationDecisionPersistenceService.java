package com.circleup.admin_service.service;

import com.circleup.admin_service.config.CorrelationIdSupport;
import com.circleup.admin_service.dto.ModerationDecisionRequest;
import com.circleup.admin_service.dto.ModerationDecisionType;
import com.circleup.admin_service.entity.EnforcementExecutionStatus;
import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.ModerationAction;
import com.circleup.admin_service.entity.ModerationActionType;
import com.circleup.admin_service.entity.ModerationEnforcementExecution;
import com.circleup.admin_service.entity.OutboxEvent;
import com.circleup.admin_service.entity.Report;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import com.circleup.admin_service.exception.OptimisticConflictException;
import com.circleup.admin_service.exception.ReportNotFoundException;
import com.circleup.admin_service.exception.SelfModerationNotAllowedException;
import com.circleup.admin_service.integration.EnforcementDispatchPort;
import com.circleup.admin_service.integration.EnforcementDispatchPort.EnforcementDispatchCommand;
import com.circleup.admin_service.repository.ModerationActionRepository;
import com.circleup.admin_service.repository.ModerationEnforcementExecutionRepository;
import com.circleup.admin_service.repository.OutboxEventRepository;
import com.circleup.admin_service.repository.ReportRepository;
import com.circleup.admin_service.security.ActorContext;
import com.circleup.admin_service.security.ActorIdentityResolver;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

/**
 * Owns atomic PostgreSQL transactions for recording moderation decisions and persisting
 * synchronous gRPC enforcement execution status separately from remote network I/O.
 */
@Service
public class ModerationDecisionPersistenceService {

    public static final String EVENT_ADMIN_MODERATION_DECISION_RECORDED = "ADMIN_MODERATION_DECISION_RECORDED";
    public static final String AGGREGATE_TYPE_REPORT = "REPORT";
    public static final String TRANSPORT_GRPC = "GRPC";

    private final ReportRepository reportRepository;
    private final ModerationActionRepository moderationActionRepository;
    private final ModerationEnforcementExecutionRepository executionRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ReportStateMachine stateMachine;
    private final ActorIdentityResolver actorIdentityResolver;
    private final AuditLogService auditLogService;
    private final EnforcementDispatchPort enforcementDispatchPort;
    private final ObjectMapper objectMapper;

    public ModerationDecisionPersistenceService(
            ReportRepository reportRepository,
            ModerationActionRepository moderationActionRepository,
            ModerationEnforcementExecutionRepository executionRepository,
            OutboxEventRepository outboxEventRepository,
            ReportStateMachine stateMachine,
            ActorIdentityResolver actorIdentityResolver,
            AuditLogService auditLogService,
            EnforcementDispatchPort enforcementDispatchPort,
            ObjectMapper objectMapper
    ) {
        this.reportRepository = reportRepository;
        this.moderationActionRepository = moderationActionRepository;
        this.executionRepository = executionRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.stateMachine = stateMachine;
        this.actorIdentityResolver = actorIdentityResolver;
        this.auditLogService = auditLogService;
        this.enforcementDispatchPort = enforcementDispatchPort;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public PreparedDecision prepareDecision(UUID reportId, ModerationDecisionRequest request, boolean grpcEnforcementEnabled) {
        ActorContext actor = actorIdentityResolver.requireAuthenticatedActor();
        Report report = reportRepository.findById(reportId)
                .orElseThrow(() -> new ReportNotFoundException(reportId));

        assertExpectedVersion(report, request.expectedVersion());
        assertNotSelfModeration(actor, report);

        ReportStatus previousStatus = report.getStatus();
        ReportStatus targetStatus = request.decision() == ModerationDecisionType.APPROVE
                ? ReportStatus.APPROVED
                : ReportStatus.DISMISSED;

        stateMachine.validateTransition(previousStatus, targetStatus);

        String summary = request.reason().trim();
        if (summary.length() < 3) {
            throw new IllegalArgumentException("reason must contain at least 3 non-whitespace characters");
        }
        String rationale = StringUtils.hasText(request.rationale()) ? request.rationale().trim() : null;
        EnforcementInstruction enforcement = request.enforcementInstruction() != null
                ? request.enforcementInstruction()
                : EnforcementInstruction.NONE;

        if (targetStatus == ReportStatus.DISMISSED && enforcement != EnforcementInstruction.NONE) {
            throw new IllegalArgumentException(
                    "enforcementInstruction must be NONE when dismissing a report"
            );
        }

        Map<String, Object> beforeState = snapshotReportState(report);

        Instant decidedAt = Instant.now();
        applyStatusTransition(report, targetStatus, actor.userId(), decidedAt);
        Report savedReport = reportRepository.saveAndFlush(report);

        ModerationActionType actionType = stateMachine.actionTypeForTransition(targetStatus);
        ModerationAction savedAction = moderationActionRepository.save(new ModerationAction(
                savedReport,
                actor.userId(),
                actionType,
                previousStatus,
                targetStatus,
                summary,
                rationale,
                enforcement
        ));

        Map<String, Object> afterState = snapshotReportState(savedReport);
        afterState.put("actionId", savedAction.getId().toString());
        afterState.put("enforcementInstruction", enforcement.name());

        auditLogService.recordEvent(
                actor,
                "MODERATION_DECISION_RECORDED",
                AGGREGATE_TYPE_REPORT,
                savedReport.getId(),
                beforeState,
                afterState
        );

        if (!grpcEnforcementEnabled) {
            enforcementDispatchPort.recordPendingEnforcement(new EnforcementDispatchCommand(
                    savedReport.getId(),
                    savedAction.getId(),
                    savedReport.getStatus(),
                    savedReport.getTargetType(),
                    savedReport.getTargetId(),
                    enforcement,
                    actor.userId(),
                    summary,
                    decidedAt
            ));
            return new PreparedDecision(savedReport, savedAction, actor, null);
        }

        boolean requiresGrpcRemoval = savedReport.getStatus() == ReportStatus.APPROVED
                && enforcement == EnforcementInstruction.CONTENT_REMOVAL_REQUESTED
                && (savedReport.getTargetType() == TargetType.EXPENSE
                || savedReport.getTargetType() == TargetType.MEDIA);

        if (!requiresGrpcRemoval) {
            return new PreparedDecision(savedReport, savedAction, actor, null);
        }

        String correlationId = resolveCorrelationId();
        ModerationEnforcementExecution pendingExecution = executionRepository.save(new ModerationEnforcementExecution(
                savedReport.getId(),
                savedAction.getId(),
                savedAction.getId(),
                savedReport.getTargetType(),
                savedReport.getTargetId().trim(),
                enforcement,
                TRANSPORT_GRPC,
                EnforcementExecutionStatus.PENDING,
                actor.userId(),
                correlationId
        ));

        return new PreparedDecision(savedReport, savedAction, actor, pendingExecution);
    }

    @Transactional
    public ModerationEnforcementExecution markEnforcementSucceeded(
            UUID executionId,
            ActorContext actor,
            String targetOutcome,
            int attemptDelta,
            boolean emitInformationalOutbox
    ) {
        ModerationEnforcementExecution execution = executionRepository.findById(executionId)
                .orElseThrow(() -> new IllegalStateException("Missing enforcement execution " + executionId));

        Instant now = Instant.now();
        execution.setStatus(EnforcementExecutionStatus.SUCCEEDED);
        execution.setTargetOutcome(targetOutcome);
        execution.setAttemptCount(execution.getAttemptCount() + Math.max(1, attemptDelta));
        execution.setLastErrorCode(null);
        execution.setLastErrorMessage(null);
        execution.setCompletedAt(now);
        ModerationEnforcementExecution saved = executionRepository.saveAndFlush(execution);

        Map<String, Object> auditAfter = new LinkedHashMap<>();
        auditAfter.put("operationId", saved.getOperationId().toString());
        auditAfter.put("targetType", saved.getTargetType().name());
        auditAfter.put("targetId", saved.getTargetId());
        auditAfter.put("transport", saved.getTransport());
        auditAfter.put("status", saved.getStatus().name());
        auditAfter.put("targetOutcome", saved.getTargetOutcome());
        auditAfter.put("attemptCount", saved.getAttemptCount());

        auditLogService.recordEvent(
                actor,
                "MODERATION_ENFORCEMENT_SUCCEEDED",
                AGGREGATE_TYPE_REPORT,
                saved.getReportId(),
                null,
                auditAfter
        );

        if (emitInformationalOutbox && !outboxEventRepository.existsByAggregateTypeAndAggregateIdAndEventType(
                AGGREGATE_TYPE_REPORT, saved.getReportId(), EVENT_ADMIN_MODERATION_DECISION_RECORDED)) {
            persistInformationalDecisionOutboxEvent(saved, actor.userId(), now);
        }

        return saved;
    }

    @Transactional
    public ModerationEnforcementExecution markEnforcementFailed(
            UUID executionId,
            ActorContext actor,
            boolean retryable,
            String errorCode,
            String errorMessage,
            int attemptDelta
    ) {
        ModerationEnforcementExecution execution = executionRepository.findById(executionId)
                .orElseThrow(() -> new IllegalStateException("Missing enforcement execution " + executionId));

        Instant now = Instant.now();
        execution.setStatus(retryable
                ? EnforcementExecutionStatus.FAILED_RETRYABLE
                : EnforcementExecutionStatus.FAILED_TERMINAL);
        execution.setAttemptCount(execution.getAttemptCount() + Math.max(1, attemptDelta));
        execution.setLastErrorCode(truncate(errorCode, 64));
        execution.setLastErrorMessage(truncate(errorMessage, 2000));
        if (!retryable) {
            execution.setCompletedAt(now);
        }
        ModerationEnforcementExecution saved = executionRepository.saveAndFlush(execution);

        Map<String, Object> auditAfter = new LinkedHashMap<>();
        auditAfter.put("operationId", saved.getOperationId().toString());
        auditAfter.put("targetType", saved.getTargetType().name());
        auditAfter.put("targetId", saved.getTargetId());
        auditAfter.put("transport", saved.getTransport());
        auditAfter.put("status", saved.getStatus().name());
        auditAfter.put("errorCode", saved.getLastErrorCode());
        auditAfter.put("attemptCount", saved.getAttemptCount());

        auditLogService.recordEvent(
                actor,
                "MODERATION_ENFORCEMENT_FAILED",
                AGGREGATE_TYPE_REPORT,
                saved.getReportId(),
                null,
                auditAfter
        );

        return saved;
    }

    private void persistInformationalDecisionOutboxEvent(
            ModerationEnforcementExecution execution,
            String actorId,
            Instant occurredAt
    ) {
        String correlationId = StringUtils.hasText(execution.getCorrelationId())
                ? execution.getCorrelationId()
                : resolveCorrelationId();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", EVENT_ADMIN_MODERATION_DECISION_RECORDED);
        payload.put("reportId", execution.getReportId().toString());
        payload.put("moderationActionId", execution.getModerationActionId().toString());
        payload.put("operationId", execution.getOperationId().toString());
        payload.put("targetType", execution.getTargetType().name());
        payload.put("targetId", execution.getTargetId());
        payload.put("enforcementInstruction", execution.getEnforcementInstruction().name());
        payload.put("enforcementTransport", execution.getTransport());
        payload.put("targetOutcome", execution.getTargetOutcome());
        payload.put("actorId", actorId);
        payload.put("occurredAt", occurredAt.toString());
        payload.put("correlationId", correlationId);

        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setEventType(EVENT_ADMIN_MODERATION_DECISION_RECORDED);
        outboxEvent.setSchemaVersion(1);
        outboxEvent.setAggregateType(AGGREGATE_TYPE_REPORT);
        outboxEvent.setAggregateId(execution.getReportId());
        outboxEvent.setPayload(objectMapper.writeValueAsString(payload));
        outboxEvent.setCorrelationId(correlationId);
        outboxEvent.setRetryCount(0);
        outboxEvent.setNextAttemptAt(occurredAt);
        outboxEvent.setCreatedAt(occurredAt);
        outboxEventRepository.save(outboxEvent);
    }

    private static void assertExpectedVersion(Report report, Long expectedVersion) {
        if (expectedVersion != null && !Objects.equals(expectedVersion, report.getVersion())) {
            throw new OptimisticConflictException(
                    "Report version mismatch: expected " + expectedVersion + " but current is " + report.getVersion()
            );
        }
    }

    private static void assertNotSelfModeration(ActorContext actor, Report report) {
        if (actor.userId().equals(report.getReporterUserId())
                || (report.getTargetOwnerId() != null && actor.userId().equals(report.getTargetOwnerId()))) {
            throw new SelfModerationNotAllowedException(
                    "Administrators cannot moderate reports they submitted or own."
            );
        }
    }

    private static void applyStatusTransition(
            Report report,
            ReportStatus targetStatus,
            String adminId,
            Instant timestamp
    ) {
        report.setStatus(targetStatus);
        switch (targetStatus) {
            case UNDER_REVIEW -> report.setAssignedAdminId(adminId);
            case PENDING -> report.setAssignedAdminId(null);
            case APPROVED, DISMISSED -> {
                if (report.getAssignedAdminId() == null) {
                    report.setAssignedAdminId(adminId);
                }
                report.setResolvedByAdminId(adminId);
                report.setResolvedAt(timestamp);
            }
        }
    }

    private static Map<String, Object> snapshotReportState(Report report) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("status", report.getStatus().name());
        state.put("priority", report.getPriority().name());
        state.put("assignedAdminId", report.getAssignedAdminId());
        state.put("resolvedByAdminId", report.getResolvedByAdminId());
        state.put("version", report.getVersion());
        return state;
    }

    private static String resolveCorrelationId() {
        String existing = MDC.get(CorrelationIdSupport.MDC_KEY);
        if (StringUtils.hasText(existing)) {
            return CorrelationIdSupport.resolveOrGenerate(existing);
        }
        return UUID.randomUUID().toString();
    }

    private static String truncate(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }

    public record PreparedDecision(
            Report report,
            ModerationAction action,
            ActorContext actor,
            ModerationEnforcementExecution pendingExecution
    ) {
    }
}
