package com.circleup.admin_service.integration;

import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.TargetType;
import java.util.UUID;

/**
 * Integration boundary for future downstream enforcement (media removal,
 * user warning/suspension, group restriction) once external service or event
 * contracts are confirmed.
 */
public interface EnforcementDispatchPort {

    void recordPendingEnforcement(
            UUID reportId,
            UUID moderationActionId,
            TargetType targetType,
            String targetId,
            EnforcementInstruction instruction
    );
}
