package com.circleup.media_service.controller;

import com.circleup.media_service.dto.MediaDetailResponse;
import com.circleup.media_service.dto.MediaDownloadResponse;
import com.circleup.media_service.dto.MediaGalleryResponse;
import com.circleup.media_service.dto.MediaThumbnailsResponse;
import com.circleup.media_service.security.ActorAuthenticationInterceptor;
import com.circleup.media_service.security.ActorAuthenticationResolver;
import com.circleup.media_service.service.MediaRetrievalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for authorized group gallery browsing, media details, and presigned retrieval URLs.
 * Only {@code READY} and {@code CLEAN} assets are exposed.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Media Gallery & Retrieval", description = "Authorized group media gallery, metadata, thumbnails, and original downloads")
public class MediaRetrievalController {

    private final MediaRetrievalService mediaRetrievalService;
    private final ActorAuthenticationResolver actorAuthenticationResolver;

    public MediaRetrievalController(
            MediaRetrievalService mediaRetrievalService,
            ActorAuthenticationResolver actorAuthenticationResolver
    ) {
        this.mediaRetrievalService = mediaRetrievalService;
        this.actorAuthenticationResolver = actorAuthenticationResolver;
    }

    @GetMapping("/groups/{groupId}/media")
    @Operation(summary = "List group media gallery", description = "Returns paginated newest-first READY and CLEAN media in the group.")
    @ApiResponse(responseCode = "200", description = "Paginated gallery returned")
    @ApiResponse(responseCode = "400", description = "Invalid groupId or pagination parameters")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Actor is not authorized to read group media")
    @ApiResponse(responseCode = "503", description = "Group authorization service unavailable")
    public ResponseEntity<MediaGalleryResponse> getGroupGallery(
            @PathVariable String groupId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest httpRequest
    ) {
        String actorUserId = resolveActor(httpRequest);
        MediaGalleryResponse response = mediaRetrievalService.getGroupGallery(groupId, actorUserId, page, size);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @GetMapping("/media/{mediaId}")
    @Operation(summary = "Get media details", description = "Returns safe metadata for a READY and CLEAN media asset.")
    @ApiResponse(responseCode = "200", description = "Media metadata returned")
    @ApiResponse(responseCode = "400", description = "Invalid mediaId")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Actor is not authorized to read this asset")
    @ApiResponse(responseCode = "404", description = "Media asset not found or not eligible for exposure")
    @ApiResponse(responseCode = "503", description = "Group authorization service unavailable")
    public ResponseEntity<MediaDetailResponse> getMediaDetails(
            @PathVariable UUID mediaId,
            HttpServletRequest httpRequest
    ) {
        String actorUserId = resolveActor(httpRequest);
        MediaDetailResponse response = mediaRetrievalService.getMediaDetails(mediaId, actorUserId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @GetMapping("/media/{mediaId}/thumbnails")
    @Operation(summary = "Get thumbnail retrieval URLs", description = "Returns short-lived presigned GET URLs for READY thumbnails.")
    @ApiResponse(responseCode = "200", description = "Thumbnail URLs returned")
    @ApiResponse(responseCode = "400", description = "Invalid mediaId")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Actor is not authorized to view thumbnails")
    @ApiResponse(responseCode = "404", description = "Media asset not found or not eligible for exposure")
    @ApiResponse(responseCode = "503", description = "Authorization or storage service unavailable")
    public ResponseEntity<MediaThumbnailsResponse> getThumbnailUrls(
            @PathVariable UUID mediaId,
            HttpServletRequest httpRequest
    ) {
        String actorUserId = resolveActor(httpRequest);
        MediaThumbnailsResponse response = mediaRetrievalService.getThumbnailUrls(mediaId, actorUserId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .body(response);
    }

    @GetMapping("/media/{mediaId}/download")
    @Operation(summary = "Get original media download URL", description = "Returns a short-lived presigned GET URL for a READY and CLEAN original object.")
    @ApiResponse(responseCode = "200", description = "Download URL returned")
    @ApiResponse(responseCode = "400", description = "Invalid mediaId")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Actor is not authorized to download this asset")
    @ApiResponse(responseCode = "404", description = "Media asset or stored object not found")
    @ApiResponse(responseCode = "503", description = "Authorization or storage service unavailable")
    public ResponseEntity<MediaDownloadResponse> getOriginalDownloadUrl(
            @PathVariable UUID mediaId,
            HttpServletRequest httpRequest
    ) {
        String actorUserId = resolveActor(httpRequest);
        MediaDownloadResponse response = mediaRetrievalService.getOriginalDownloadUrl(mediaId, actorUserId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .body(response);
    }

    private String resolveActor(HttpServletRequest httpRequest) {
        Object cachedActor = httpRequest.getAttribute(ActorAuthenticationInterceptor.AUTHENTICATED_USER_ID_ATTR);
        return cachedActor instanceof String resolved
                ? resolved
                : actorAuthenticationResolver.resolveAuthenticatedUserId(httpRequest);
    }
}
