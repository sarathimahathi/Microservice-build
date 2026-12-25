package com.circleup.admin_service.controller;

import com.circleup.admin_service.config.OpenApiConfig;
import com.circleup.admin_service.dto.ModerationActionResponse;
import com.circleup.admin_service.dto.ModerationDecisionRequest;
import com.circleup.admin_service.dto.ModerationDecisionResponse;
import com.circleup.admin_service.dto.PageResponse;
import com.circleup.admin_service.dto.ReportDetailResponse;
import com.circleup.admin_service.dto.ReportSummaryResponse;
import com.circleup.admin_service.dto.UpdateReportStatusRequest;
import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.ReportPriority;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import com.circleup.admin_service.exception.ApiErrorResponse;
import com.circleup.admin_service.security.AdminRoles;
import com.circleup.admin_service.service.ModerationDecisionService;
import com.circleup.admin_service.service.ReportQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/reports")
@PreAuthorize(AdminRoles.HAS_ADMIN_OR_MODERATOR)
@Tag(name = "Admin Moderation Reports", description = "Moderation queue, report lifecycle transitions, decisions, and history (ADMIN or MODERATOR)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class AdminReportController {

    private final ReportQueryService reportQueryService;
    private final ModerationDecisionService moderationDecisionService;

    public AdminReportController(
            ReportQueryService reportQueryService,
            ModerationDecisionService moderationDecisionService
    ) {
        this.reportQueryService = reportQueryService;
        this.moderationDecisionService = moderationDecisionService;
    }

    @GetMapping
    @Operation(
            summary = "List and filter reports",
            description = "Returns paginated moderation reports filtered by status, category, priority, target, assignee, or creation date range."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Paginated report summaries returned"),
            @ApiResponse(responseCode = "400", description = "Invalid filter, sort field, or page bounds",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer JWT",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Requires ADMIN or MODERATOR role",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<PageResponse<ReportSummaryResponse>> listReports(
            @Parameter(description = "Filter by lifecycle status") @RequestParam(required = false) ReportStatus status,
            @Parameter(description = "Filter by report category") @RequestParam(required = false) ReportCategory category,
            @Parameter(description = "Filter by triage priority") @RequestParam(required = false) ReportPriority priority,
            @Parameter(description = "Filter by target resource type") @RequestParam(required = false) TargetType targetType,
            @Parameter(description = "Filter by target resource identifier") @RequestParam(required = false) String targetId,
            @Parameter(description = "Filter by assigned moderator/admin ID") @RequestParam(required = false) String assignedAdminId,
            @Parameter(description = "Inclusive lower bound for createdAt (ISO-8601 UTC)") @RequestParam(required = false) Instant createdFrom,
            @Parameter(description = "Inclusive upper bound for createdAt (ISO-8601 UTC)") @RequestParam(required = false) Instant createdTo,
            @Parameter(description = "Zero-based page index") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size (1..100)") @RequestParam(defaultValue = "20") int size,
            @Parameter(description = "Sort field: createdAt, updatedAt, priority, or status") @RequestParam(defaultValue = "createdAt") String sortBy,
            @Parameter(description = "Sort direction: ASC or DESC") @RequestParam(defaultValue = "DESC") Sort.Direction direction
    ) {
        return ResponseEntity.ok(reportQueryService.listReports(
                status,
                category,
                priority,
                targetType,
                targetId,
                assignedAdminId,
                createdFrom,
                createdTo,
                page,
                size,
                sortBy,
                direction
        ));
    }

    @GetMapping("/pending")
    @Operation(
            summary = "View pending moderation queue",
            description = "Returns PENDING reports ordered deterministically by semantic priority (URGENT > HIGH > NORMAL > LOW), oldest createdAt first, and id."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Paginated pending queue returned"),
            @ApiResponse(responseCode = "400", description = "Invalid page bounds",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer JWT",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Requires ADMIN or MODERATOR role",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<PageResponse<ReportSummaryResponse>> listPendingReports(
            @Parameter(description = "Zero-based page index") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size (1..100)") @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(reportQueryService.listPendingQueue(page, size));
    }

    @GetMapping("/{reportId}")
    @Operation(
            summary = "Retrieve report details",
            description = "Returns full report details including reason, evidence snapshot, version, and resolution metadata."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Report details returned",
                    content = @Content(schema = @Schema(implementation = ReportDetailResponse.class))),
            @ApiResponse(responseCode = "400", description = "Malformed report UUID",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer JWT",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Requires ADMIN or MODERATOR role",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Report not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<ReportDetailResponse> getReportDetails(
            @Parameter(description = "Report UUID") @PathVariable UUID reportId
    ) {
        return ResponseEntity.ok(reportQueryService.getReportDetails(reportId));
    }

    @PatchMapping("/{reportId}/status")
    @Operation(
            summary = "Update report status",
            description = "Executes a validated lifecycle transition (PENDING <-> UNDER_REVIEW, or to terminal APPROVED/DISMISSED) with optimistic concurrency checking."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Report status updated",
                    content = @Content(schema = @Schema(implementation = ReportDetailResponse.class))),
            @ApiResponse(responseCode = "400", description = "Missing required reason or invalid payload",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer JWT",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Insufficient role or self-moderation blocked",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Report not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Invalid state transition or optimistic locking conflict",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<ReportDetailResponse> updateReportStatus(
            @Parameter(description = "Report UUID") @PathVariable UUID reportId,
            @Valid @RequestBody UpdateReportStatusRequest request
    ) {
        return ResponseEntity.ok(moderationDecisionService.updateStatus(reportId, request));
    }

    @PostMapping("/{reportId}/decisions")
    @Operation(
            summary = "Record moderation decision",
            description = "Records an APPROVE or DISMISS decision transactionally alongside an immutable ModerationAction and AdminAuditLog."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Moderation decision recorded",
                    content = @Content(schema = @Schema(implementation = ModerationDecisionResponse.class))),
            @ApiResponse(responseCode = "400", description = "Invalid decision payload or missing reason",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer JWT",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Insufficient role or self-moderation blocked",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Report not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Report already resolved or optimistic locking conflict",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<ModerationDecisionResponse> recordDecision(
            @Parameter(description = "Report UUID") @PathVariable UUID reportId,
            @Valid @RequestBody ModerationDecisionRequest request
    ) {
        return ResponseEntity.ok(moderationDecisionService.recordDecision(reportId, request));
    }

    @GetMapping("/{reportId}/history")
    @Operation(
            summary = "View report moderation history",
            description = "Returns chronological, read-only moderation actions recorded for a report."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Moderation action history returned"),
            @ApiResponse(responseCode = "400", description = "Invalid UUID or page bounds",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer JWT",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Requires ADMIN or MODERATOR role",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Report not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<PageResponse<ModerationActionResponse>> getModerationHistory(
            @Parameter(description = "Report UUID") @PathVariable UUID reportId,
            @Parameter(description = "Zero-based page index") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size (1..100)") @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(reportQueryService.getModerationHistory(reportId, page, size));
    }
}
