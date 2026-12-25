package com.circleup.media_service.controller;

import com.circleup.media_service.dto.MediaDetailResponse;
import com.circleup.media_service.dto.UpdateMediaMetadataRequest;
import com.circleup.media_service.security.ActorAuthenticationInterceptor;
import com.circleup.media_service.security.ActorAuthenticationResolver;
import com.circleup.media_service.service.MediaManagementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for authorized metadata updates and idempotent soft deletion of media assets.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Media Management", description = "Update media metadata and safely delete owned group media")
public class MediaManagementController {

    private final MediaManagementService mediaManagementService;
    private final ActorAuthenticationResolver actorAuthenticationResolver;

    public MediaManagementController(
            MediaManagementService mediaManagementService,
            ActorAuthenticationResolver actorAuthenticationResolver
    ) {
        this.mediaManagementService = mediaManagementService;
        this.actorAuthenticationResolver = actorAuthenticationResolver;
    }

    @PatchMapping("/media/{mediaId}")
    @Operation(
            summary = "Update media caption",
            description = "Updates mutable caption metadata for an eligible READY and CLEAN media asset owned by the actor."
    )
    @ApiResponse(responseCode = "200", description = "Media metadata updated")
    @ApiResponse(responseCode = "400", description = "Invalid mediaId or caption payload")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Actor lacks group write permission or does not own this asset")
    @ApiResponse(responseCode = "404", description = "Media asset not found or already deleted")
    @ApiResponse(responseCode = "409", description = "Media asset is not in an eligible READY and CLEAN state")
    @ApiResponse(responseCode = "503", description = "Group authorization service unavailable")
    public ResponseEntity<MediaDetailResponse> updateMediaMetadata(
            @PathVariable UUID mediaId,
            @Valid @RequestBody UpdateMediaMetadataRequest request,
            HttpServletRequest httpRequest
    ) {
        String actorUserId = resolveActor(httpRequest);
        MediaDetailResponse response = mediaManagementService.updateMetadata(mediaId, actorUserId, request);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @DeleteMapping("/media/{mediaId}")
    @Operation(
            summary = "Delete media asset",
            description = "Idempotently soft-deletes an eligible READY and CLEAN media asset owned by the actor, "
                    + "clears album associations and cover references, releases committed group quota once, "
                    + "and removes MinIO objects post-commit."
    )
    @ApiResponse(responseCode = "204", description = "Media asset deleted or already deleted")
    @ApiResponse(responseCode = "400", description = "Invalid mediaId")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Actor lacks group write permission or does not own this asset")
    @ApiResponse(responseCode = "404", description = "Media asset not found")
    @ApiResponse(responseCode = "409", description = "Media asset cannot be deleted in its current lifecycle state")
    @ApiResponse(responseCode = "503", description = "Group authorization service unavailable")
    public ResponseEntity<Void> deleteMedia(
            @PathVariable UUID mediaId,
            HttpServletRequest httpRequest
    ) {
        String actorUserId = resolveActor(httpRequest);
        mediaManagementService.deleteMedia(mediaId, actorUserId);
        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .build();
    }

    private String resolveActor(HttpServletRequest httpRequest) {
        Object cachedActor = httpRequest.getAttribute(ActorAuthenticationInterceptor.AUTHENTICATED_USER_ID_ATTR);
        return cachedActor instanceof String resolved
                ? resolved
                : actorAuthenticationResolver.resolveAuthenticatedUserId(httpRequest);
    }
}
