package com.circleup.media_service.service;

import java.time.Instant;
import java.util.UUID;

/**
 * Validated Admin Service {@code ADMIN_ENFORCEMENT_REQUESTED} event targeting a Media Service asset
 * for {@code CONTENT_REMOVAL_REQUESTED} enforcement.
 */
public record AdminEnforcementEvent(
        UUID eventId,
        String eventType,
        int schemaVersion,
        Instant occurredAt,
        String aggregateType,
        UUID aggregateId,
        UUID reportId,
        UUID moderationActionId,
        String targetType,
        UUID targetMediaId,
        String rawTargetMediaId,
        String enforcementInstruction,
        String actorId,
        String reason,
        String correlationId
) {
}
