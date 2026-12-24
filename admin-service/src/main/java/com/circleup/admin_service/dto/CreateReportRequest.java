package com.circleup.admin_service.dto;

import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.TargetType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;

/**
 * Request payload for submitting a moderation report.
 * Reporter identity is never accepted from the client; it is resolved strictly from the verified JWT.
 */
public record CreateReportRequest(
        @NotNull(message = "targetType is required")
        TargetType targetType,

        @NotBlank(message = "targetId must not be blank")
        @Size(max = 64, message = "targetId must not exceed 64 characters")
        String targetId,

        @Size(max = 64, message = "targetOwnerId must not exceed 64 characters")
        String targetOwnerId,

        @NotNull(message = "category is required")
        ReportCategory category,

        @NotBlank(message = "reason must not be blank")
        @Size(min = 5, max = 2000, message = "reason must be between 5 and 2000 characters")
        String reason,

        @Size(max = 20, message = "evidenceSnapshot must not contain more than 20 entries")
        Map<@NotBlank @Size(max = 64) String, Object> evidenceSnapshot
) {
}
