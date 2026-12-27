package com.circleup.admin_service.service;

import com.circleup.admin_service.dto.CreateReportRequest;
import com.circleup.admin_service.dto.ReportCreatedResponse;
import com.circleup.admin_service.entity.Report;
import com.circleup.admin_service.entity.ReportPriority;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.exception.DuplicateReportException;
import com.circleup.admin_service.mapper.ModerationMapper;
import com.circleup.admin_service.repository.ReportRepository;
import com.circleup.admin_service.security.ActorContext;
import com.circleup.admin_service.security.ActorIdentityResolver;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class ReportIntakeService {

    private static final List<ReportStatus> ACTIVE_STATUSES = List.of(
            ReportStatus.PENDING,
            ReportStatus.UNDER_REVIEW
    );

    private final ReportRepository reportRepository;
    private final ReportPriorityPolicy priorityPolicy;
    private final ActorIdentityResolver actorIdentityResolver;
    private final AuditLogService auditLogService;
    private final ModerationMapper mapper;

    public ReportIntakeService(
            ReportRepository reportRepository,
            ReportPriorityPolicy priorityPolicy,
            ActorIdentityResolver actorIdentityResolver,
            AuditLogService auditLogService,
            ModerationMapper mapper
    ) {
        this.reportRepository = reportRepository;
        this.priorityPolicy = priorityPolicy;
        this.actorIdentityResolver = actorIdentityResolver;
        this.auditLogService = auditLogService;
        this.mapper = mapper;
    }

    @Transactional
    public ReportCreatedResponse submitReport(CreateReportRequest request) {
        ActorContext actor = actorIdentityResolver.requireAuthenticatedActor();

        String normalizedTargetId = request.targetId().trim();
        String normalizedTargetOwnerId = StringUtils.hasText(request.targetOwnerId())
                ? request.targetOwnerId().trim()
                : null;
        String normalizedReason = request.reason().trim();
        if (normalizedReason.length() < 5) {
            throw new IllegalArgumentException("reason must contain at least 5 non-whitespace characters");
        }

        if (reportRepository.existsByReporterUserIdAndTargetTypeAndTargetIdAndStatusIn(
                actor.userId(),
                request.targetType(),
                normalizedTargetId,
                ACTIVE_STATUSES
        )) {
            throw new DuplicateReportException(
                    "An active report already exists for this target from the current user."
            );
        }

        ReportPriority assignedPriority = priorityPolicy.determinePriority(
                request.category(),
                request.targetType()
        );

        Report report = new Report(
                actor.userId(),
                request.targetType(),
                normalizedTargetId,
                normalizedTargetOwnerId,
                request.category(),
                normalizedReason,
                request.evidenceSnapshot(),
                assignedPriority
        );

        Report saved;
        try {
            saved = reportRepository.saveAndFlush(report);
        } catch (DataIntegrityViolationException ex) {
            throw new DuplicateReportException(
                    "An active report already exists for this target from the current user."
            );
        }

        Map<String, Object> afterState = new LinkedHashMap<>();
        afterState.put("targetType", saved.getTargetType().name());
        afterState.put("targetId", saved.getTargetId());
        afterState.put("category", saved.getCategory().name());
        afterState.put("status", saved.getStatus().name());
        afterState.put("priority", saved.getPriority().name());

        auditLogService.recordEvent(
                actor,
                "REPORT_SUBMITTED",
                "REPORT",
                saved.getId(),
                null,
                afterState
        );

        return mapper.toCreatedResponse(saved);
    }
}
