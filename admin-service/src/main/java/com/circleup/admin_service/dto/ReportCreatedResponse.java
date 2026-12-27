package com.circleup.admin_service.dto;

import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.ReportPriority;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import java.time.Instant;
import java.util.UUID;

public record ReportCreatedResponse(
        UUID id,
        TargetType targetType,
        String targetId,
        ReportCategory category,
        ReportStatus status,
        ReportPriority priority,
        Instant createdAt
) {
}
