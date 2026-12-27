package com.circleup.admin_service.dto;

import com.circleup.admin_service.entity.EnforcementExecutionStatus;
import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.TargetType;
import java.time.Instant;
import java.util.UUID;

/**
 * Current execution status for external moderation enforcement associated with a report.
 */
public record EnforcementExecutionResponse(
        UUID id,
        UUID reportId,
        UUID moderationActionId,
        UUID operationId,
        TargetType targetType,
        String targetId,
        EnforcementInstruction enforcementInstruction,
        String transport,
        EnforcementExecutionStatus status,
        String targetOutcome,
        int attemptCount,
        String lastErrorCode,
        String lastErrorMessage,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt
) {
}
