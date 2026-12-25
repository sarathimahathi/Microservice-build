package com.circleup.admin_service.service;

import com.circleup.admin_service.dto.ModerationDecisionRequest;
import com.circleup.admin_service.dto.ModerationDecisionResponse;
import com.circleup.admin_service.dto.ModerationDecisionType;
import com.circleup.admin_service.dto.ReportDetailResponse;
import com.circleup.admin_service.dto.UpdateReportStatusRequest;
import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.ModerationAction;
import com.circleup.admin_service.entity.ModerationActionType;
import com.circleup.admin_service.entity.Report;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.exception.OptimisticConflictException;
import com.circleup.admin_service.exception.ReportNotFoundException;
import com.circleup.admin_service.exception.SelfModerationNotAllowedException;
import com.circleup.admin_service.integration.EnforcementDispatchPort;
import com.circleup.admin_service.integration.EnforcementDispatchPort.EnforcementDispatchCommand;
import com.circleup.admin_service.mapper.ModerationMapper;
import com.circleup.admin_service.repository.ModerationActionRepository;
import com.circleup.admin_service.repository.ReportRepository;
import com.circleup.admin_service.security.ActorContext;
import com.circleup.admin_service.security.ActorIdentityResolver;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class ModerationDecisionService {

    private final ReportRepository reportRepository;
    private final ModerationActionRepository moderationActionRepository;
    private final ReportStateMachine stateMachine;
    private final ActorIdentityResolver actorIdentityResolver;
    private final AuditLogService auditLogService;
    private final EnforcementDispatchPort enforcementDispatchPort;
    private final ModerationMapper mapper;

    public ModerationDecisionService(
            ReportRepository reportRepository,
            ModerationActionRepository moderationActionRepository,
            ReportStateMachine stateMachine,
            ActorIdentityResolver actorIdentityResolver,
            AuditLogService auditLogService,
            EnforcementDispatchPort enforcementDispatchPort,
            ModerationMapper mapper
    ) {
        this.reportRepository = reportRepository;
        this.moderationActionRepository = moderationActionRepository;
        this.stateMachine = stateMachine;
        this.actorIdentityResolver = actorIdentityResolver;
        this.auditLogService = auditLogService;
        this.enforcementDispatchPort = enforcementDispatchPort;
        this.mapper = mapper;
    }

    @Transactional
    public ReportDetailResponse updateStatus(UUID reportId, UpdateReportStatusRequest request) {
        ActorContext actor = actorIdentityResolver.requireAuthenticatedActor();
        Report report = reportRepository.findById(reportId)
                .orElseThrow(() -> new ReportNotFoundException(reportId));

        assertExpectedVersion(report, request.expectedVersion());
        assertNotSelfModeration(actor, report);

        ReportStatus previousStatus = report.getStatus();
        ReportStatus targetStatus = request.targetStatus();
        stateMachine.validateTransition(previousStatus, targetStatus);

        String trimmedReason = StringUtils.hasText(request.reason()) ? request.reason().trim() : null;
        if (stateMachine.requiresReason(targetStatus) && !StringUtils.hasText(trimmedReason)) {
            throw new IllegalArgumentException(
                    "reason is required when transitioning a report to " + targetStatus
            );
        }

        String actionSummary = trimmedReason != null
                ? trimmedReason
                : "Claimed report for moderation review";

        Map<String, Object> beforeState = snapshotReportState(report);

        applyStatusTransition(report, targetStatus, actor.userId(), Instant.now());
        Report savedReport = reportRepository.saveAndFlush(report);

        ModerationActionType actionType = stateMachine.actionTypeForTransition(targetStatus);
        moderationActionRepository.save(new ModerationAction(
                savedReport,
                actor.userId(),
                actionType,
                previousStatus,
                targetStatus,
                actionSummary,
                null,
                EnforcementInstruction.NONE
        ));

        auditLogService.recordEvent(
                actor,
                "REPORT_STATUS_CHANGED",
                "REPORT",
                savedReport.getId(),
                beforeState,
                snapshotReportState(savedReport)
        );

        return mapper.toDetailResponse(savedReport);
    }

    @Transactional
    public ModerationDecisionResponse recordDecision(UUID reportId, ModerationDecisionRequest request) {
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
                "REPORT",
                savedReport.getId(),
                beforeState,
                afterState
        );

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

        return mapper.toDecisionResponse(savedAction, savedReport);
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
}
