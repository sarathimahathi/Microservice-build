package com.circleup.admin_service.controller;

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
import com.circleup.admin_service.security.AdminRoles;
import com.circleup.admin_service.service.ModerationDecisionService;
import com.circleup.admin_service.service.ReportQueryService;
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
    public ResponseEntity<PageResponse<ReportSummaryResponse>> listReports(
            @RequestParam(required = false) ReportStatus status,
            @RequestParam(required = false) ReportCategory category,
            @RequestParam(required = false) ReportPriority priority,
            @RequestParam(required = false) TargetType targetType,
            @RequestParam(required = false) String targetId,
            @RequestParam(required = false) String assignedAdminId,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "DESC") Sort.Direction direction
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
    public ResponseEntity<PageResponse<ReportSummaryResponse>> listPendingReports(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(reportQueryService.listPendingQueue(page, size));
    }

    @GetMapping("/{reportId}")
    public ResponseEntity<ReportDetailResponse> getReportDetails(@PathVariable UUID reportId) {
        return ResponseEntity.ok(reportQueryService.getReportDetails(reportId));
    }

    @PatchMapping("/{reportId}/status")
    public ResponseEntity<ReportDetailResponse> updateReportStatus(
            @PathVariable UUID reportId,
            @Valid @RequestBody UpdateReportStatusRequest request
    ) {
        return ResponseEntity.ok(moderationDecisionService.updateStatus(reportId, request));
    }

    @PostMapping("/{reportId}/decisions")
    public ResponseEntity<ModerationDecisionResponse> recordDecision(
            @PathVariable UUID reportId,
            @Valid @RequestBody ModerationDecisionRequest request
    ) {
        return ResponseEntity.ok(moderationDecisionService.recordDecision(reportId, request));
    }

    @GetMapping("/{reportId}/history")
    public ResponseEntity<PageResponse<ModerationActionResponse>> getModerationHistory(
            @PathVariable UUID reportId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(reportQueryService.getModerationHistory(reportId, page, size));
    }
}
