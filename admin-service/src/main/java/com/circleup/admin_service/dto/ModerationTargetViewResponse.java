package com.circleup.admin_service.dto;

import com.circleup.admin_service.entity.TargetType;
import java.util.Map;
import java.util.UUID;

/**
 * Sanitized metadata snapshot retrieved over internal gRPC from Expense or Media Service
 * so moderators can review a reported target without exposing storage internals or raw bytes.
 */
public record ModerationTargetViewResponse(
        UUID reportId,
        TargetType targetType,
        String targetId,
        String sourceService,
        Map<String, Object> metadata
) {
}
