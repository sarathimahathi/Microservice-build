package com.circleup.admin_service.integration;

import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.TargetType;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Phase 4 no-op adapter: logs recorded enforcement instructions locally without
 * invoking unconfirmed external services.
 */
@Component
public class NoOpEnforcementDispatchAdapter implements EnforcementDispatchPort {

    private static final Logger log = LoggerFactory.getLogger(NoOpEnforcementDispatchAdapter.class);

    @Override
    public void recordPendingEnforcement(
            UUID reportId,
            UUID moderationActionId,
            TargetType targetType,
            String targetId,
            EnforcementInstruction instruction
    ) {
        if (instruction == null || instruction == EnforcementInstruction.NONE) {
            return;
        }
        log.info(
                "Recorded enforcement instruction={} for reportId={} actionId={} targetType={} targetId={} (external dispatch deferred pending downstream contract)",
                instruction,
                reportId,
                moderationActionId,
                targetType,
                targetId
        );
    }
}
