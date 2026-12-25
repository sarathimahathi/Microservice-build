package com.circleup.admin_service.dto;

import com.circleup.admin_service.entity.ReportStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "Request payload for transitioning a report status")
public record UpdateReportStatusRequest(
        @Schema(description = "Target lifecycle status", example = "UNDER_REVIEW")
        @NotNull(message = "targetStatus is required")
        ReportStatus targetStatus,

        @Schema(description = "Transition reason (required when transitioning to PENDING, APPROVED, or DISMISSED)", example = "Claimed for moderator investigation")
        @Size(max = 255, message = "reason must not exceed 255 characters")
        String reason,

        @Schema(description = "Optional optimistic concurrency version from the latest read", example = "0")
        Long expectedVersion
) {
}
