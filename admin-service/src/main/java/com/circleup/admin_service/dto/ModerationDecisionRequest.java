package com.circleup.admin_service.dto;

import com.circleup.admin_service.entity.EnforcementInstruction;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "Request payload for recording a final moderation decision")
public record ModerationDecisionRequest(
        @Schema(description = "Decision outcome", example = "APPROVE")
        @NotNull(message = "decision is required")
        ModerationDecisionType decision,

        @Schema(description = "Concise moderation decision reason", example = "Confirmed duplicate fraudulent expense claim")
        @NotBlank(message = "reason must not be blank")
        @Size(min = 3, max = 255, message = "reason must be between 3 and 255 characters")
        String reason,

        @Schema(description = "Optional internal moderation rationale", example = "Matched identical receipt hash and timestamp.")
        @Size(max = 2000, message = "rationale must not exceed 2000 characters")
        String rationale,

        @Schema(description = "Recorded enforcement instruction (must be NONE when decision is DISMISS)", example = "USER_WARNED")
        EnforcementInstruction enforcementInstruction,

        @Schema(description = "Optional optimistic concurrency version from the latest read", example = "1")
        Long expectedVersion
) {
}
