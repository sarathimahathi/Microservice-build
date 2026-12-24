package com.circleup.media_service.controller;

import com.circleup.media_service.dto.CompleteUploadRequest;
import com.circleup.media_service.dto.CompleteUploadResponse;
import com.circleup.media_service.security.ActorAuthenticationInterceptor;
import com.circleup.media_service.security.ActorAuthenticationResolver;
import com.circleup.media_service.service.UploadCompletionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for confirming and verifying completed direct-to-MinIO uploads.
 */
@RestController
@RequestMapping("/api/v1/media")
@Tag(name = "Media Uploads", description = "Upload-session creation and completion verification for private group media")
public class MediaCompletionController {

    private final UploadCompletionService uploadCompletionService;
    private final ActorAuthenticationResolver actorAuthenticationResolver;

    public MediaCompletionController(
            UploadCompletionService uploadCompletionService,
            ActorAuthenticationResolver actorAuthenticationResolver
    ) {
        this.uploadCompletionService = uploadCompletionService;
        this.actorAuthenticationResolver = actorAuthenticationResolver;
    }

    @PostMapping("/{mediaId}/complete")
    @Operation(
            summary = "Complete and verify media upload",
            description = "Verifies session ownership, expiry, and server-side MinIO object metadata, "
                    + "transitions media to UPLOADED, reconciles storage quota, and records a transactional "
                    + "outbox event for downstream validation, malware scanning, and thumbnail generation."
    )
    @ApiResponse(responseCode = "200", description = "Upload verified and marked UPLOADED")
    @ApiResponse(responseCode = "400", description = "Uploaded object failed size or MIME verification")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Authenticated actor does not own this upload session")
    @ApiResponse(responseCode = "404", description = "Media asset, upload session, or uploaded MinIO object not found")
    @ApiResponse(responseCode = "409", description = "Invalid lifecycle state, quota conflict, or concurrent lock conflict")
    @ApiResponse(responseCode = "410", description = "Upload session expired")
    @ApiResponse(responseCode = "413", description = "Uploaded object exceeds 10 MB limit")
    @ApiResponse(responseCode = "503", description = "Object storage service unavailable")
    public ResponseEntity<CompleteUploadResponse> completeUpload(
            @PathVariable UUID mediaId,
            @RequestBody(required = false) CompleteUploadRequest request,
            HttpServletRequest httpRequest
    ) {
        Object cachedActor = httpRequest.getAttribute(ActorAuthenticationInterceptor.AUTHENTICATED_USER_ID_ATTR);
        String actorUserId = cachedActor instanceof String resolved
                ? resolved
                : actorAuthenticationResolver.resolveAuthenticatedUserId(httpRequest);
        CompleteUploadResponse response = uploadCompletionService.completeUpload(mediaId, actorUserId, request);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }
}
