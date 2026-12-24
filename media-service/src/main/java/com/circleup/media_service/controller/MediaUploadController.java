package com.circleup.media_service.controller;

import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.security.ActorAuthenticationInterceptor;
import com.circleup.media_service.security.ActorAuthenticationResolver;
import com.circleup.media_service.service.UploadSessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for initiating media upload sessions within a group.
 */
@RestController
@RequestMapping("/api/v1/groups/{groupId}/media")
@Tag(name = "Media Uploads", description = "Upload-session creation for private group media")
public class MediaUploadController {

    private final UploadSessionService uploadSessionService;
    private final ActorAuthenticationResolver actorAuthenticationResolver;

    public MediaUploadController(
            UploadSessionService uploadSessionService,
            ActorAuthenticationResolver actorAuthenticationResolver
    ) {
        this.uploadSessionService = uploadSessionService;
        this.actorAuthenticationResolver = actorAuthenticationResolver;
    }

    @PostMapping("/uploads")
    @Operation(
            summary = "Create media upload intent",
            description = "Authorizes group upload permission, validates declared image metadata, reserves quota, "
                    + "and returns a short-lived presigned MinIO POST upload policy enforcing exact Content-Type, "
                    + "object key, and 1..10485760 byte size range. Upload completion must still verify actual "
                    + "object size, decoded image validity, malware scan status, and quota reconciliation."
    )
    @ApiResponse(responseCode = "201", description = "Upload intent created")
    @ApiResponse(responseCode = "400", description = "Invalid upload metadata or group identifier")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Actor is not authorized to upload to this group")
    @ApiResponse(responseCode = "409", description = "Group storage quota exceeded or concurrent update conflict")
    @ApiResponse(responseCode = "413", description = "Declared file size exceeds 10 MB limit")
    @ApiResponse(responseCode = "503", description = "Group authorization or object storage service unavailable")
    public ResponseEntity<UploadIntentResponse> createUploadIntent(
            @PathVariable String groupId,
            @Valid @RequestBody CreateUploadIntentRequest request,
            HttpServletRequest httpRequest
    ) {
        Object cachedActor = httpRequest.getAttribute(ActorAuthenticationInterceptor.AUTHENTICATED_USER_ID_ATTR);
        String actorUserId = cachedActor instanceof String resolved
                ? resolved
                : actorAuthenticationResolver.resolveAuthenticatedUserId(httpRequest);
        UploadIntentResponse response = uploadSessionService.createUploadIntent(groupId, actorUserId, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(response);
    }
}
