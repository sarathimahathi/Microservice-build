package com.circleup.admin_service.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record AdminAuditLogResponse(
        UUID id,
        String actorId,
        String actorRoles,
        String eventType,
        String entityType,
        UUID entityId,
        String correlationId,
        Map<String, Object> beforeState,
        Map<String, Object> afterState,
        Instant createdAt
) {
}
