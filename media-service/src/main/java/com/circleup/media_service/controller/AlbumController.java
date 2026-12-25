package com.circleup.media_service.controller;

import com.circleup.media_service.dto.AddAlbumItemRequest;
import com.circleup.media_service.dto.AlbumDetailResponse;
import com.circleup.media_service.dto.AlbumItemResponse;
import com.circleup.media_service.dto.AlbumListResponse;
import com.circleup.media_service.dto.AlbumResponse;
import com.circleup.media_service.dto.CreateAlbumRequest;
import com.circleup.media_service.security.ActorAuthenticationInterceptor;
import com.circleup.media_service.security.ActorAuthenticationResolver;
import com.circleup.media_service.service.AlbumService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for authorized group album creation, listing, detail inspection, item curation,
 * and safe album deletion without deleting underlying media assets or MinIO objects.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Albums Management", description = "Create, list, inspect, populate, and remove group photo albums")
public class AlbumController {

    private final AlbumService albumService;
    private final ActorAuthenticationResolver actorAuthenticationResolver;

    public AlbumController(
            AlbumService albumService,
            ActorAuthenticationResolver actorAuthenticationResolver
    ) {
        this.albumService = albumService;
        this.actorAuthenticationResolver = actorAuthenticationResolver;
    }

    @PostMapping("/groups/{groupId}/albums")
    @Operation(summary = "Create group album", description = "Creates a new album in the group for an authorized writer.")
    @ApiResponse(responseCode = "201", description = "Album created")
    @ApiResponse(responseCode = "400", description = "Invalid album request or groupId")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Actor is not authorized to create albums in this group")
    @ApiResponse(responseCode = "409", description = "An album with this name already exists in the group")
    @ApiResponse(responseCode = "503", description = "Group authorization service unavailable")
    public ResponseEntity<AlbumResponse> createAlbum(
            @PathVariable String groupId,
            @Valid @RequestBody CreateAlbumRequest request,
            HttpServletRequest httpRequest
    ) {
        String actorUserId = resolveActor(httpRequest);
        AlbumResponse response = albumService.createAlbum(groupId, actorUserId, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @GetMapping("/groups/{groupId}/albums")
    @Operation(summary = "List group albums", description = "Returns paginated newest-first albums belonging to the group.")
    @ApiResponse(responseCode = "200", description = "Paginated group albums returned")
    @ApiResponse(responseCode = "400", description = "Invalid groupId or pagination parameters")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Actor is not authorized to read group albums")
    @ApiResponse(responseCode = "503", description = "Group authorization service unavailable")
    public ResponseEntity<AlbumListResponse> listGroupAlbums(
            @PathVariable String groupId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest httpRequest
    ) {
        String actorUserId = resolveActor(httpRequest);
        AlbumListResponse response = albumService.listGroupAlbums(groupId, actorUserId, page, size);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @GetMapping("/albums/{albumId}")
    @Operation(summary = "Get album details", description = "Returns album metadata and paginated READY and CLEAN media entries.")
    @ApiResponse(responseCode = "200", description = "Album details returned")
    @ApiResponse(responseCode = "400", description = "Invalid albumId or pagination parameters")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Actor is not authorized to view this album")
    @ApiResponse(responseCode = "404", description = "Album not found")
    @ApiResponse(responseCode = "503", description = "Group authorization service unavailable")
    public ResponseEntity<AlbumDetailResponse> getAlbumDetails(
            @PathVariable UUID albumId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest httpRequest
    ) {
        String actorUserId = resolveActor(httpRequest);
        AlbumDetailResponse response = albumService.getAlbumDetails(albumId, actorUserId, page, size);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @PostMapping("/albums/{albumId}/items")
    @Operation(summary = "Add media to album", description = "Associates a same-group READY and CLEAN media asset with the album.")
    @ApiResponse(responseCode = "201", description = "Media asset added to album")
    @ApiResponse(responseCode = "400", description = "Invalid albumId or request body")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Actor is not authorized to modify this album")
    @ApiResponse(responseCode = "404", description = "Album or same-group media asset not found")
    @ApiResponse(responseCode = "409", description = "Media asset is ineligible or already exists in the album")
    @ApiResponse(responseCode = "503", description = "Group authorization service unavailable")
    public ResponseEntity<AlbumItemResponse> addMediaToAlbum(
            @PathVariable UUID albumId,
            @Valid @RequestBody AddAlbumItemRequest request,
            HttpServletRequest httpRequest
    ) {
        String actorUserId = resolveActor(httpRequest);
        AlbumItemResponse response = albumService.addMediaToAlbum(albumId, actorUserId, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @DeleteMapping("/albums/{albumId}/items/{mediaId}")
    @Operation(summary = "Remove media from album", description = "Removes only the album association without deleting the media asset.")
    @ApiResponse(responseCode = "204", description = "Album item association removed")
    @ApiResponse(responseCode = "400", description = "Invalid albumId or mediaId")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Actor is not authorized to modify this album")
    @ApiResponse(responseCode = "404", description = "Album or album item association not found")
    @ApiResponse(responseCode = "503", description = "Group authorization service unavailable")
    public ResponseEntity<Void> removeMediaFromAlbum(
            @PathVariable UUID albumId,
            @PathVariable UUID mediaId,
            HttpServletRequest httpRequest
    ) {
        String actorUserId = resolveActor(httpRequest);
        albumService.removeMediaFromAlbum(albumId, mediaId, actorUserId);
        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .build();
    }

    @DeleteMapping("/albums/{albumId}")
    @Operation(summary = "Delete album", description = "Deletes the album and its item associations while preserving media assets.")
    @ApiResponse(responseCode = "204", description = "Album deleted")
    @ApiResponse(responseCode = "400", description = "Invalid albumId")
    @ApiResponse(responseCode = "401", description = "Authentication required")
    @ApiResponse(responseCode = "403", description = "Actor is not authorized to delete this album")
    @ApiResponse(responseCode = "404", description = "Album not found")
    @ApiResponse(responseCode = "503", description = "Group authorization service unavailable")
    public ResponseEntity<Void> deleteAlbum(
            @PathVariable UUID albumId,
            HttpServletRequest httpRequest
    ) {
        String actorUserId = resolveActor(httpRequest);
        albumService.deleteAlbum(albumId, actorUserId);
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
