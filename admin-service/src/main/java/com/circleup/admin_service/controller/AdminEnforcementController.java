package com.circleup.admin_service.controller;

import com.circleup.admin_service.config.OpenApiConfig;
import com.circleup.admin_service.dto.EnforcementExecutionResponse;
import com.circleup.admin_service.dto.ModerationTargetViewResponse;
import com.circleup.admin_service.exception.ApiErrorResponse;
import com.circleup.admin_service.security.AdminRoles;
import com.circleup.admin_service.service.ModerationEnforcementCoordinator;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exposes internal gRPC moderation target inspection, execution status tracking, and
 * idempotent retry endpoints for administrators and moderators.
 */
@RestController
@RequestMapping("/api/v1/admin/reports")
@PreAuthorize(AdminRoles.HAS_ADMIN_OR_MODERATOR)
@Tag(name = "Admin Moderation Enforcement", description = "Target moderation view and synchronous enforcement tracking (ADMIN or MODERATOR)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class AdminEnforcementController {

    private final ModerationEnforcementCoordinator enforcementCoordinator;

    public AdminEnforcementController(ModerationEnforcementCoordinator enforcementCoordinator) {
        this.enforcementCoordinator = enforcementCoordinator;
    }

    @GetMapping("/{reportId}/target-view")
    @Operation(
            summary = "Inspect reported target via internal gRPC",
            description = "Retrieves sanitized Expense or Media metadata directly from the owning service over internal gRPC."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Target moderation view returned",
                    content = @Content(schema = @Schema(implementation = ModerationTargetViewResponse.class))),
            @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer JWT",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Requires ADMIN or MODERATOR role",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Report not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "Target service unavailable over gRPC",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<ModerationTargetViewResponse> getTargetModerationView(
            @Parameter(description = "Report UUID") @PathVariable UUID reportId
    ) {
        return ResponseEntity.ok(enforcementCoordinator.getTargetModerationView(reportId));
    }

    @GetMapping("/{reportId}/enforcement")
    @Operation(
            summary = "View enforcement execution status",
            description = "Returns the tracked synchronous gRPC enforcement state for an approved moderation report."
    )
    public ResponseEntity<EnforcementExecutionResponse> getEnforcementStatus(
            @Parameter(description = "Report UUID") @PathVariable UUID reportId
    ) {
        return ResponseEntity.ok(enforcementCoordinator.getExecutionStatus(reportId));
    }

    @PostMapping("/{reportId}/enforcement/retry")
    @Operation(
            summary = "Retry failed retryable moderation enforcement",
            description = "Re-executes pending or retryable enforcement against the target service using the original idempotent operation ID."
    )
    public ResponseEntity<EnforcementExecutionResponse> retryEnforcement(
            @Parameter(description = "Report UUID") @PathVariable UUID reportId
    ) {
        return ResponseEntity.ok(enforcementCoordinator.retryEnforcement(reportId));
    }
}
