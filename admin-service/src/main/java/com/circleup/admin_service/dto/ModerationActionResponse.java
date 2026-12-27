package com.circleup.admin_service.dto;

import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.ModerationActionType;
import com.circleup.admin_service.entity.ReportStatus;
import java.time.Instant;
import java.util.UUID;

public record ModerationActionResponse(
        UUID id,
        UUID reportId,
        String adminId,
        ModerationActionType actionType,
        ReportStatus previousStatus,
        ReportStatus newStatus,
        String reason,
        String rationale,
        EnforcementInstruction enforcementInstruction,
        Instant createdAt
) {
}
