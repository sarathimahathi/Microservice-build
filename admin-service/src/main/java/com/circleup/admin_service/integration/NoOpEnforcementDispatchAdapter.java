package com.circleup.admin_service.integration;

import com.circleup.admin_service.entity.EnforcementInstruction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Optional no-op adapter active only when {@code circleup.outbox.enforcement.enabled=false}.
 * Logs non-delivered enforcement instructions explicitly as unimplemented/disabled.
 */
@Component
@ConditionalOnProperty(name = "circleup.outbox.enforcement.enabled", havingValue = "false")
public class NoOpEnforcementDispatchAdapter implements EnforcementDispatchPort {

    private static final Logger log = LoggerFactory.getLogger(NoOpEnforcementDispatchAdapter.class);

    @Override
    public void recordPendingEnforcement(EnforcementDispatchCommand command) {
        if (command == null || command.instruction() == null || command.instruction() == EnforcementInstruction.NONE) {
            return;
        }
        log.warn(
                "Durable enforcement outbox disabled; instruction={} for reportId={} actionId={} targetType={} targetId={} was NOT queued for delivery",
                command.instruction(),
                command.reportId(),
                command.moderationActionId(),
                command.targetType(),
                command.targetId()
        );
    }
}
