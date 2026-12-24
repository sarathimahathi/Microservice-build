package com.circleup.admin_service.controller;

import com.circleup.admin_service.dto.AdminAuditLogResponse;
import com.circleup.admin_service.dto.PageResponse;
import com.circleup.admin_service.security.AdminRoles;
import com.circleup.admin_service.service.AuditLogService;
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
public class AdminAuditLogController {

    private final AuditLogService auditLogService;

    public AdminAuditLogController(AuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    @GetMapping
    public ResponseEntity<PageResponse<AdminAuditLogResponse>> listAuditLogs(
            @RequestParam(required = false) String actorId,
            @RequestParam(required = false) String eventType,
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) UUID entityId,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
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
