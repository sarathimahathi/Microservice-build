package com.circleup.media_service.security;

import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.Album;
import com.circleup.media_service.entity.AlbumItem;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.MediaThumbnail;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.ThumbnailStatus;
import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.repository.AlbumItemRepository;
import com.circleup.media_service.repository.AlbumRepository;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.service.MinioStorageService;
import com.circleup.media_service.service.UploadSessionService;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end Spring MVC + PostgreSQL security boundary assessment verifying fail-closed
 * authentication, group authorization denial/outage handling, cross-group resource isolation,
 * and documenting the current upload-completion group-removal authorization gap.
 */
@SpringBootTest(properties = {
    "media.processing.scheduler-enabled=false",
    "media.upload.cleanup-enabled=false"
})
class SecurityAuthorizationAssessmentTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private UploadSessionService uploadSessionService;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private MediaThumbnailRepository mediaThumbnailRepository;

    @Autowired
    private UploadSessionRepository uploadSessionRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private AlbumRepository albumRepository;

    @Autowired
    private AlbumItemRepository albumItemRepository;

    @Autowired
    private StorageUsageRepository storageUsageRepository;

    @Autowired
    private MediaAuditLogRepository mediaAuditLogRepository;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

    @MockitoBean
    private MinioStorageService minioStorageService;

    private MockMvc mockMvc;
    private final List<String> groupsToCleanup = new ArrayList<>();

    @BeforeEach
    void setUpMockMvc() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
    }

    @AfterEach
    void cleanupTestRecords() {
        for (String groupId : groupsToCleanup) {
            mediaAuditLogRepository.deleteAll(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(groupId));

            albumRepository.findByGroupIdOrderByCreatedAtDesc(groupId).forEach(album -> {
                albumItemRepository.deleteAll(
                        albumItemRepository.findByAlbumIdOrderBySortOrderAscCreatedAtAsc(album.getId()));
                albumRepository.delete(album);
            });

            List<MediaAsset> assets = new ArrayList<>();
            for (MediaStatus status : MediaStatus.values()) {
                assets.addAll(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(groupId, status));
            }
            for (MediaAsset asset : assets) {
                mediaThumbnailRepository.deleteAll(mediaThumbnailRepository.findByMediaAssetId(asset.getId()));
                outboxEventRepository.deleteAll(
                        outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("MEDIA_ASSET", asset.getId()));
                uploadSessionRepository.deleteAll(
                        uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(asset.getId()));
            }
            mediaAssetRepository.deleteAll(assets);
            storageUsageRepository.findByGroupId(groupId).ifPresent(storageUsageRepository::delete);
        }
        groupsToCleanup.clear();
    }

    @Test
    void rejectsMissingBlankSpoofedHeadersBodyUserIdsAndOverlongActorIdsAcrossAllEndpoints() throws Exception {
        UUID anyId = UUID.randomUUID();

        // Missing principal + spoofed X-User-Id + body actor fields across all endpoints
        mockMvc.perform(post("/api/v1/groups/sec-grp/media/uploads")
                        .header("X-User-Id", "spoofed-actor")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalFilename\":\"a.png\",\"contentType\":\"image/png\",\"expectedSizeBytes\":100,\"userId\":\"spoofed\",\"uploadedBy\":\"spoofed\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/media/" + anyId + "/complete")
                        .header("X-User-Id", "spoofed-actor")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"actorUserId\":\"spoofed\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/groups/sec-grp/media").header("X-User-Id", "spoofed-actor"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/media/" + anyId).header("X-User-Id", "spoofed-actor"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/media/" + anyId + "/thumbnails").header("X-User-Id", "spoofed-actor"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/media/" + anyId + "/download").header("X-User-Id", "spoofed-actor"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(patch("/api/v1/media/" + anyId)
                        .header("X-User-Id", "spoofed-actor")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caption\":\"Updated\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/media/" + anyId).header("X-User-Id", "spoofed-actor"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/groups/sec-grp/albums")
                        .header("X-User-Id", "spoofed-actor")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Album\",\"createdBy\":\"spoofed\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/groups/sec-grp/albums").header("X-User-Id", "spoofed-actor"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/albums/" + anyId).header("X-User-Id", "spoofed-actor"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/albums/" + anyId + "/items")
                        .header("X-User-Id", "spoofed-actor")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mediaAssetId\":\"" + anyId + "\",\"addedBy\":\"spoofed\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/albums/" + anyId + "/items/" + anyId).header("X-User-Id", "spoofed-actor"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/albums/" + anyId).header("X-User-Id", "spoofed-actor"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/groups/sec-grp/storage-usage").header("X-User-Id", "spoofed-actor"))
                .andExpect(status().isUnauthorized());

        // Blank Principal across endpoints -> 401
        mockMvc.perform(post("/api/v1/groups/sec-grp/media/uploads")
                        .with(jwt().jwt(token -> token.subject("   ")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalFilename\":\"a.png\",\"contentType\":\"image/png\",\"expectedSizeBytes\":100}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/groups/sec-grp/storage-usage").with(jwt().jwt(token -> token.subject(""))))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/groups/sec-grp/albums")
                        .with(jwt().jwt(token -> token.subject("\t ")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Album\"}"))
                .andExpect(status().isUnauthorized());

        // Overlong (>100 char) actor identifier rejected -> 400 consistently across all service entry points
        String overlongActor = "u".repeat(101);
        mockMvc.perform(post("/api/v1/groups/sec-grp/media/uploads")
                        .with(jwt().jwt(token -> token.subject(overlongActor)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalFilename\":\"a.png\",\"contentType\":\"image/png\",\"expectedSizeBytes\":100}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/media/" + anyId + "/complete").with(jwt().jwt(token -> token.subject(overlongActor))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/groups/sec-grp/media").with(jwt().jwt(token -> token.subject(overlongActor))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/media/" + anyId).with(jwt().jwt(token -> token.subject(overlongActor))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/groups/sec-grp/albums")
                        .with(jwt().jwt(token -> token.subject(overlongActor)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Valid\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/groups/sec-grp/storage-usage").with(jwt().jwt(token -> token.subject(overlongActor))))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(groupAuthorizationClient, minioStorageService);
    }

    @Test
    void acceptsValidHundredCharacterActorIdWhenAuthorized() throws Exception {
        String groupId = newTestGroup("sec-100char");
        String actor100 = "u".repeat(100);
        doNothing().when(groupAuthorizationClient).verifyReadPermission(groupId, actor100);

        mockMvc.perform(get("/api/v1/groups/" + groupId + "/storage-usage")
                        .with(jwt().jwt(token -> token.subject(actor100))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groupId").value(groupId));

        verify(groupAuthorizationClient).verifyReadPermission(groupId, actor100);
    }

    @Test
    void enforcesGroupPermissionDenialAndAuthorizationServiceOutageFailClosed() throws Exception {
        String groupId = newTestGroup("sec-authz");
        UUID mediaId = persistReadyCleanAsset(groupId, "owner-1").getId();
        UUID albumId = persistAlbum(groupId, "owner-1", "Shared").getId();

        // Explicit 403 denials across upload, read, and write permissions
        doThrow(new GroupAccessDeniedException("Upload denied"))
                .when(groupAuthorizationClient).verifyUploadPermission(groupId, "outsider");
        doThrow(new GroupAccessDeniedException("Read denied"))
                .when(groupAuthorizationClient).verifyReadPermission(groupId, "outsider");
        doThrow(new GroupAccessDeniedException("Write denied"))
                .when(groupAuthorizationClient).verifyWritePermission(groupId, "outsider");

        mockMvc.perform(post("/api/v1/groups/" + groupId + "/media/uploads")
                        .with(jwt().jwt(token -> token.subject("outsider")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalFilename\":\"a.png\",\"contentType\":\"image/png\",\"expectedSizeBytes\":1024}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/groups/" + groupId + "/media").with(jwt().jwt(token -> token.subject("outsider"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/groups/" + groupId + "/albums")
                        .with(jwt().jwt(token -> token.subject("outsider")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Blocked\"}"))
                .andExpect(status().isForbidden());

        // Group Service unavailable / read timeout -> 503 fail closed, no DB/MinIO side effects
        doThrow(new AuthorizationServiceException("Group Service timeout", new SocketTimeoutException("Read timed out")))
                .when(groupAuthorizationClient).verifyUploadPermission(groupId, "member-1");
        doThrow(new AuthorizationServiceException("Group Service unavailable"))
                .when(groupAuthorizationClient).verifyReadPermission(groupId, "member-1");
        doThrow(new AuthorizationServiceException("Group Service unavailable"))
                .when(groupAuthorizationClient).verifyWritePermission(groupId, "member-1");

        mockMvc.perform(post("/api/v1/groups/" + groupId + "/media/uploads")
                        .with(jwt().jwt(token -> token.subject("member-1")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalFilename\":\"a.png\",\"contentType\":\"image/png\",\"expectedSizeBytes\":1024}"))
                .andExpect(status().isServiceUnavailable());
        mockMvc.perform(get("/api/v1/media/" + mediaId + "/download").with(jwt().jwt(token -> token.subject("member-1"))))
                .andExpect(status().isServiceUnavailable());
        mockMvc.perform(get("/api/v1/media/" + mediaId + "/thumbnails").with(jwt().jwt(token -> token.subject("member-1"))))
                .andExpect(status().isServiceUnavailable());
        mockMvc.perform(delete("/api/v1/albums/" + albumId).with(jwt().jwt(token -> token.subject("member-1"))))
                .andExpect(status().isServiceUnavailable());

        assertThat(storageUsageRepository.findByGroupId(groupId)).isEmpty();
        assertThat(albumRepository.findById(albumId)).isPresent();
        verify(minioStorageService, never()).generatePresignedPostUpload(anyString(), anyString(), anyLong(), anyLong(), any());
        verify(minioStorageService, never()).generatePresignedGetUrl(anyString(), any());
    }

    @Test
    void preventsCrossGroupAccessAcrossGalleryDetailsThumbnailsDownloadAlbumsAndStorageUsage() throws Exception {
        String groupA = newTestGroup("sec-grp-a");
        String groupB = newTestGroup("sec-grp-b");

        MediaAsset assetB = persistReadyCleanAsset(groupB, "owner-b");
        persistReadyThumb(assetB, ThumbnailVariant.SMALL);
        Album albumA = persistAlbum(groupA, "user-a", "Album A");
        Album albumB = persistAlbum(groupB, "owner-b", "Album B");
        persistAlbumItem(albumB, assetB, "owner-b");

        // user-a belongs ONLY to groupA and is denied on groupB
        doNothing().when(groupAuthorizationClient).verifyReadPermission(groupA, "user-a");
        doNothing().when(groupAuthorizationClient).verifyWritePermission(groupA, "user-a");
        doThrow(new GroupAccessDeniedException("Not a member of groupB"))
                .when(groupAuthorizationClient).verifyReadPermission(groupB, "user-a");
        doThrow(new GroupAccessDeniedException("Not a member of groupB"))
                .when(groupAuthorizationClient).verifyWritePermission(groupB, "user-a");

        mockMvc.perform(get("/api/v1/groups/" + groupB + "/media").with(jwt().jwt(token -> token.subject("user-a"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/media/" + assetB.getId()).with(jwt().jwt(token -> token.subject("user-a"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/media/" + assetB.getId() + "/thumbnails").with(jwt().jwt(token -> token.subject("user-a"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/media/" + assetB.getId() + "/download").with(jwt().jwt(token -> token.subject("user-a"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/groups/" + groupB + "/albums")
                        .with(jwt().jwt(token -> token.subject("user-a")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Intrusion\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/groups/" + groupB + "/albums").with(jwt().jwt(token -> token.subject("user-a"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/albums/" + albumB.getId()).with(jwt().jwt(token -> token.subject("user-a"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/albums/" + albumB.getId() + "/items")
                        .with(jwt().jwt(token -> token.subject("user-a")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mediaAssetId\":\"" + assetB.getId() + "\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/albums/" + albumB.getId() + "/items/" + assetB.getId())
                        .with(jwt().jwt(token -> token.subject("user-a"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/albums/" + albumB.getId()).with(jwt().jwt(token -> token.subject("user-a"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/groups/" + groupB + "/storage-usage").with(jwt().jwt(token -> token.subject("user-a"))))
                .andExpect(status().isForbidden());

        // Also cannot link groupB's media into user-a's own groupA album (returns 404 without leaking existence)
        mockMvc.perform(post("/api/v1/albums/" + albumA.getId() + "/items")
                        .with(jwt().jwt(token -> token.subject("user-a")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mediaAssetId\":\"" + assetB.getId() + "\"}"))
                .andExpect(status().isNotFound());

        assertThat(albumRepository.findById(albumB.getId())).isPresent();
        assertThat(albumItemRepository.existsByAlbumIdAndMediaAssetId(albumB.getId(), assetB.getId())).isTrue();
        verifyNoInteractions(minioStorageService);
    }

    @Test
    @DisplayName("Hardened upload completion blocks removed group member (403) and auth outage (503) before MinIO or quota changes")
    void blocksRemovedGroupMemberAndAuthorizationOutageDuringUploadCompletion() throws Exception {
        String groupId = newTestGroup("sec-comp-hard");
        String actorId = "user-removed-later";

        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, actorId);
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        String key = "groups/" + groupId + "/originals/" + UUID.randomUUID();
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/originals")).thenReturn(key);
        when(minioStorageService.generatePresignedPostUpload(
                anyString(), anyString(), anyLong(), anyLong(), any(Duration.class)))
                .thenReturn(new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media",
                        Map.of("key", key)
                ));

        UploadIntentResponse intent = uploadSessionService.createUploadIntent(
                groupId,
                actorId,
                new CreateUploadIntentRequest("photo.png", "image/png", 2048L, null)
        );
        Mockito.clearInvocations(groupAuthorizationClient);

        // Simulate user removal from group before completion -> 403 before statObject or quota change
        doThrow(new GroupAccessDeniedException("User removed from group"))
                .when(groupAuthorizationClient).verifyUploadPermission(groupId, actorId);

        mockMvc.perform(post("/api/v1/media/" + intent.mediaAssetId() + "/complete")
                        .with(jwt().jwt(token -> token.subject(actorId))))
                .andExpect(status().isForbidden());

        // Simulate authorization outage -> 503 before statObject or quota change
        doThrow(new AuthorizationServiceException("Group Service unavailable"))
                .when(groupAuthorizationClient).verifyUploadPermission(groupId, actorId);

        mockMvc.perform(post("/api/v1/media/" + intent.mediaAssetId() + "/complete")
                        .with(jwt().jwt(token -> token.subject(actorId))))
                .andExpect(status().isServiceUnavailable());

        verify(minioStorageService, never()).statObject(anyString());
        assertThat(storageUsageRepository.findByGroupId(groupId).orElseThrow().getUsedBytes()).isZero();
        assertThat(storageUsageRepository.findByGroupId(groupId).orElseThrow().getReservedBytes()).isEqualTo(2048L);

        // Restore upload permission -> completion succeeds
        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, actorId);
        when(minioStorageService.statObject(key))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(2048L, "image/png", "\"etag\"", null));

        mockMvc.perform(post("/api/v1/media/" + intent.mediaAssetId() + "/complete")
                        .with(jwt().jwt(token -> token.subject(actorId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mediaStatus").value("UPLOADED"));

        assertThat(storageUsageRepository.findByGroupId(groupId).orElseThrow().getUsedBytes()).isEqualTo(2048L);
        assertThat(storageUsageRepository.findByGroupId(groupId).orElseThrow().getReservedBytes()).isZero();
    }

    private String newTestGroup(String prefix) {
        String id = prefix + "-" + UUID.randomUUID();
        groupsToCleanup.add(id);
        return id;
    }

    private MediaAsset persistReadyCleanAsset(String groupId, String uploadedBy) {
        MediaAsset asset = new MediaAsset();
        asset.setGroupId(groupId);
        asset.setUploadedBy(uploadedBy);
        asset.setObjectKey("groups/" + groupId + "/originals/" + UUID.randomUUID());
        asset.setBucketName("circleup-media");
        asset.setOriginalFilename("photo.png");
        asset.setContentType("image/png");
        asset.setSizeBytes(4096L);
        asset.setWidth(800);
        asset.setHeight(600);
        asset.setStatus(MediaStatus.READY);
        asset.setScanStatus(ScanStatus.CLEAN);
        asset.setCreatedAt(Instant.now());
        asset.setUpdatedAt(Instant.now());
        return mediaAssetRepository.saveAndFlush(asset);
    }

    private void persistReadyThumb(MediaAsset asset, ThumbnailVariant variant) {
        MediaThumbnail thumb = new MediaThumbnail();
        thumb.setMediaAsset(asset);
        thumb.setVariant(variant);
        thumb.setObjectKey("groups/" + asset.getGroupId() + "/thumbnails/" + asset.getId() + "/" + variant.name().toLowerCase());
        thumb.setBucketName("circleup-media");
        thumb.setContentType("image/png");
        thumb.setWidth(200);
        thumb.setHeight(150);
        thumb.setSizeBytes(512L);
        thumb.setStatus(ThumbnailStatus.READY);
        mediaThumbnailRepository.saveAndFlush(thumb);
    }

    private Album persistAlbum(String groupId, String createdBy, String name) {
        Album album = new Album();
        album.setGroupId(groupId);
        album.setName(name);
        album.setCreatedBy(createdBy);
        album.setCreatedAt(Instant.now());
        album.setUpdatedAt(Instant.now());
        return albumRepository.saveAndFlush(album);
    }

    private void persistAlbumItem(Album album, MediaAsset asset, String addedBy) {
        AlbumItem item = new AlbumItem();
        item.setAlbum(album);
        item.setMediaAsset(asset);
        item.setAddedBy(addedBy);
        item.setSortOrder(0);
        item.setCreatedAt(Instant.now());
        albumItemRepository.saveAndFlush(item);
    }
}
