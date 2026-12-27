package com.circleup.media_service.controller;

import com.circleup.media_service.dto.StorageUsageResponse;
import com.circleup.media_service.security.ActorAuthenticationInterceptor;
import com.circleup.media_service.security.ActorAuthenticationResolver;
import com.circleup.media_service.service.StorageQuotaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for authorized group storage quota and usage inspection.
 * Quota updates remain internal/operational until administrative role authorization is established.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Storage Quota & Usage", description = "View authorized group storage quota, reservations, and committed usage")
public class StorageUsageController {

    private final StorageQuotaService storageQuotaService;
    private final ActorAuthenticationResolver actorAuthenticationResolver;

    public StorageUsageController(
            StorageQuotaService storageQuotaService,
            ActorAuthenticationResolver actorAuthenticationResolver
    ) {
        this.storageQuotaService = storageQuotaService;
        this.actorAuthenticationResolver = actorAuthenticationResolver;
    }

    @GetMapping("/groups/{groupId}/storage-usage")
    @Operation(
            summary = "Get group storage usage",
            description = "Returns the group's storage quota limit, used bytes, active reserved bytes, "
                    + "available bytes, usage percentage, and asset count for an authorized reader."
    )
    @ApiResponse(responseCode = "200", description = "Group storage usage returned")
    @ApiResponse(responseCode = "400", description = "Invalid groupId")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Actor is not authorized to read group storage usage")
    @ApiResponse(responseCode = "503", description = "Group authorization service unavailable")
    public ResponseEntity<StorageUsageResponse> getGroupStorageUsage(
            @PathVariable String groupId,
            HttpServletRequest httpRequest
    ) {
        Object cachedActor = httpRequest.getAttribute(ActorAuthenticationInterceptor.AUTHENTICATED_USER_ID_ATTR);
        String actorUserId = cachedActor instanceof String resolved
                ? resolved
                : actorAuthenticationResolver.resolveAuthenticatedUserId(httpRequest);
        StorageUsageResponse response = storageQuotaService.getGroupStorageUsage(groupId, actorUserId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }
}
