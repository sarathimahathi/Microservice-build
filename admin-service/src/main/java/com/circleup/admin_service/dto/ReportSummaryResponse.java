package com.circleup.admin_service.dto;

import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.ReportPriority;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import java.time.Instant;
import java.util.UUID;

public record ReportSummaryResponse(
        UUID id,
        String reporterUserId,
        TargetType targetType,
        String targetId,
        String targetOwnerId,
        ReportCategory category,
        ReportStatus status,
        ReportPriority priority,
        String assignedAdminId,
        String resolvedByAdminId,
        Instant resolvedAt,
        Long version,
        Instant createdAt,
        Instant updatedAt
) {
}
