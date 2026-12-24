package com.circleup.admin_service.controller;

import com.circleup.admin_service.config.OpenApiConfig;
import com.circleup.admin_service.dto.AdminAuditLogResponse;
import com.circleup.admin_service.dto.PageResponse;
import com.circleup.admin_service.exception.ApiErrorResponse;
import com.circleup.admin_service.security.AdminRoles;
import com.circleup.admin_service.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/audit-logs")
@PreAuthorize(AdminRoles.HAS_ADMIN)
@Tag(name = "Admin Audit Logs", description = "Read-only immutable administrative audit trail (ADMIN only)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class AdminAuditLogController {

    private final AuditLogService auditLogService;

    public AdminAuditLogController(AuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    @GetMapping
    @Operation(
            summary = "Query administrative audit logs",
            description = "Returns reverse-chronological read-only audit records filtered by actor, event type, entity, or date range."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Paginated audit logs returned"),
            @ApiResponse(responseCode = "400", description = "Invalid filter or page bounds",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer JWT",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Requires ADMIN role",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<PageResponse<AdminAuditLogResponse>> listAuditLogs(
            @Parameter(description = "Filter by authenticated actor ID") @RequestParam(required = false) String actorId,
            @Parameter(description = "Filter by audit event type") @RequestParam(required = false) String eventType,
            @Parameter(description = "Filter by audited entity type") @RequestParam(required = false) String entityType,
            @Parameter(description = "Filter by audited entity UUID") @RequestParam(required = false) UUID entityId,
            @Parameter(description = "Inclusive lower bound for createdAt (ISO-8601 UTC)") @RequestParam(required = false) Instant createdFrom,
            @Parameter(description = "Inclusive upper bound for createdAt (ISO-8601 UTC)") @RequestParam(required = false) Instant createdTo,
            @Parameter(description = "Zero-based page index") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size (1..100)") @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(auditLogService.queryAuditLogs(
                actorId,
                eventType,
                entityType,
                entityId,
                createdFrom,
                createdTo,
                page,
                size
        ));
    }
}
