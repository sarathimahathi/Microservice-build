package com.circleup.admin_service.dto;

import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.ReportPriority;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record ReportDetailResponse(
        UUID id,
        String reporterUserId,
        TargetType targetType,
        String targetId,
        String targetOwnerId,
        ReportCategory category,
        String reason,
        Map<String, Object> evidenceSnapshot,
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
