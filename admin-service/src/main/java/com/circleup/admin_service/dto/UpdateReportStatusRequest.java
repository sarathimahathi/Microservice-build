package com.circleup.admin_service.dto;

import com.circleup.admin_service.entity.ReportStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateReportStatusRequest(
        @NotNull(message = "targetStatus is required")
        ReportStatus targetStatus,

        @Size(max = 255, message = "reason must not exceed 255 characters")
        String reason,

        Long expectedVersion
) {
}
