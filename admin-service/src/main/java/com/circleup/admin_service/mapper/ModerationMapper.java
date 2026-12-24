package com.circleup.admin_service.mapper;

import com.circleup.admin_service.dto.AdminAuditLogResponse;
import com.circleup.admin_service.dto.ModerationActionResponse;
import com.circleup.admin_service.dto.ModerationDecisionResponse;
import com.circleup.admin_service.dto.ReportCreatedResponse;
import com.circleup.admin_service.dto.ReportDetailResponse;
import com.circleup.admin_service.dto.ReportSummaryResponse;
import com.circleup.admin_service.entity.AdminAuditLog;
import com.circleup.admin_service.entity.ModerationAction;
import com.circleup.admin_service.entity.Report;
import org.springframework.stereotype.Component;

@Component
public class ModerationMapper {

    public ReportCreatedResponse toCreatedResponse(Report report) {
        return new ReportCreatedResponse(
                report.getId(),
                report.getTargetType(),
                report.getTargetId(),
                report.getCategory(),
                report.getStatus(),
                report.getPriority(),
                report.getCreatedAt()
        );
    }

    public ReportSummaryResponse toSummaryResponse(Report report) {
        return new ReportSummaryResponse(
                report.getId(),
                report.getReporterUserId(),
                report.getTargetType(),
                report.getTargetId(),
                report.getTargetOwnerId(),
                report.getCategory(),
                report.getStatus(),
                report.getPriority(),
                report.getAssignedAdminId(),
                report.getResolvedByAdminId(),
                report.getResolvedAt(),
                report.getVersion(),
                report.getCreatedAt(),
                report.getUpdatedAt()
        );
    }

    public ReportDetailResponse toDetailResponse(Report report) {
        return new ReportDetailResponse(
                report.getId(),
                report.getReporterUserId(),
                report.getTargetType(),
                report.getTargetId(),
                report.getTargetOwnerId(),
                report.getCategory(),
                report.getReason(),
                report.getEvidenceSnapshot(),
                report.getStatus(),
                report.getPriority(),
                report.getAssignedAdminId(),
                report.getResolvedByAdminId(),
                report.getResolvedAt(),
                report.getVersion(),
                report.getCreatedAt(),
                report.getUpdatedAt()
        );
    }

    public ModerationActionResponse toActionResponse(ModerationAction action) {
        return new ModerationActionResponse(
                action.getId(),
                action.getReport().getId(),
                action.getAdminId(),
                action.getActionType(),
                action.getPreviousStatus(),
                action.getNewStatus(),
                action.getDecisionSummary(),
                action.getRationale(),
                action.getEnforcementInstruction(),
                action.getCreatedAt()
        );
    }

    public ModerationDecisionResponse toDecisionResponse(ModerationAction action, Report report) {
        return new ModerationDecisionResponse(
                action.getId(),
                report.getId(),
                action.getActionType(),
                action.getPreviousStatus(),
                action.getNewStatus(),
                action.getDecisionSummary(),
                action.getRationale(),
                action.getEnforcementInstruction(),
                action.getAdminId(),
                report.getVersion(),
                action.getCreatedAt()
        );
    }

    public AdminAuditLogResponse toAuditLogResponse(AdminAuditLog auditLog) {
        return new AdminAuditLogResponse(
                auditLog.getId(),
                auditLog.getActorId(),
                auditLog.getActorRoles(),
                auditLog.getEventType(),
                auditLog.getEntityType(),
                auditLog.getEntityId(),
                auditLog.getCorrelationId(),
                auditLog.getBeforeState(),
                auditLog.getAfterState(),
                auditLog.getCreatedAt()
        );
    }
}
