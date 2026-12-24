package com.circleup.admin_service.dto;

import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.TargetType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;

/**
 * Request payload for submitting a moderation report.
 * Reporter identity is never accepted from the client; it is resolved strictly from the verified JWT.
 */
@Schema(description = "Request payload for submitting a moderation report")
public record CreateReportRequest(
        @Schema(description = "Type of CircleUp resource being reported", example = "EXPENSE")
        @NotNull(message = "targetType is required")
        TargetType targetType,

        @Schema(description = "Opaque identifier of the target resource", example = "exp-9001")
        @NotBlank(message = "targetId must not be blank")
        @Size(max = 64, message = "targetId must not exceed 64 characters")
        String targetId,

        @Schema(description = "Optional opaque identifier of the target resource owner", example = "user-202")
        @Size(max = 64, message = "targetOwnerId must not exceed 64 characters")
        String targetOwnerId,

        @Schema(description = "Moderation category", example = "FRAUD")
        @NotNull(message = "category is required")
        ReportCategory category,

        @Schema(description = "Detailed explanation from the reporting user", example = "Duplicate receipt submitted twice for reimbursement.")
        @NotBlank(message = "reason must not be blank")
        @Size(min = 5, max = 2000, message = "reason must be between 5 and 2000 characters")
        String reason,

        @Schema(description = "Optional point-in-time evidence metadata (up to 20 entries)", example = "{\"receiptNumber\":\"RCP-55\",\"amount\":250.0}")
        @Size(max = 20, message = "evidenceSnapshot must not contain more than 20 entries")
        Map<@NotBlank @Size(max = 64) String, Object> evidenceSnapshot
) {
}
