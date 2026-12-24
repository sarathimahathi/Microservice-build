package com.circleup.admin_service.dto;

import com.circleup.admin_service.entity.EnforcementInstruction;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ModerationDecisionRequest(
        @NotNull(message = "decision is required")
        ModerationDecisionType decision,

        @NotBlank(message = "reason must not be blank")
        @Size(min = 3, max = 255, message = "reason must be between 3 and 255 characters")
        String reason,

        @Size(max = 2000, message = "rationale must not exceed 2000 characters")
        String rationale,

        EnforcementInstruction enforcementInstruction,

        Long expectedVersion
) {
}
