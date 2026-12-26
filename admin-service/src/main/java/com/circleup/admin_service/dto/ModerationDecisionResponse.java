package com.circleup.admin_service.dto;

import com.circleup.admin_service.entity.EnforcementExecutionStatus;
import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.ModerationActionType;
import com.circleup.admin_service.entity.ReportStatus;
import java.time.Instant;
import java.util.UUID;

public record ModerationDecisionResponse(
        UUID actionId,
        UUID reportId,
        ModerationActionType actionType,
        ReportStatus previousStatus,
        ReportStatus newStatus,
        String reason,
        String rationale,
        EnforcementInstruction enforcementInstruction,
        String adminId,
        Long reportVersion,
        Instant decidedAt,
        EnforcementExecutionStatus enforcementStatus,
        String enforcementOutcome,
        UUID enforcementOperationId
) {
    public ModerationDecisionResponse(
            UUID actionId,
            UUID reportId,
            ModerationActionType actionType,
            ReportStatus previousStatus,
            ReportStatus newStatus,
            String reason,
            String rationale,
            EnforcementInstruction enforcementInstruction,
            String adminId,
            Long reportVersion,
            Instant decidedAt
    ) {
        this(
                actionId,
                reportId,
                actionType,
                previousStatus,
                newStatus,
                reason,
                rationale,
                enforcementInstruction,
                adminId,
                reportVersion,
                decidedAt,
                null,
                null,
                null
        );
    }
}
