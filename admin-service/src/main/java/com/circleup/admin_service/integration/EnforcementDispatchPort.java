package com.circleup.admin_service.integration;

import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import java.time.Instant;
import java.util.UUID;

/**
 * Integration boundary for downstream enforcement of approved moderation decisions
 * (e.g. durable outbox dispatch for {@code MEDIA} {@code CONTENT_REMOVAL_REQUESTED}).
 */
public interface EnforcementDispatchPort {

    void recordPendingEnforcement(EnforcementDispatchCommand command);

    record EnforcementDispatchCommand(
            UUID reportId,
            UUID moderationActionId,
            ReportStatus reportStatus,
            TargetType targetType,
            String targetId,
            EnforcementInstruction instruction,
            String actorId,
            String reason,
            Instant occurredAt
    ) {
    }
}
