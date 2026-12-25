package com.circleup.media_service.service;

import com.circleup.media_service.dto.AddAlbumItemRequest;
import com.circleup.media_service.dto.AlbumDetailResponse;
import com.circleup.media_service.dto.AlbumResponse;
import com.circleup.media_service.dto.CreateAlbumRequest;
import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.MediaDetailResponse;
import com.circleup.media_service.dto.MediaGalleryResponse;
import com.circleup.media_service.dto.StorageUsageResponse;
import com.circleup.media_service.dto.UpdateMediaMetadataRequest;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.Album;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.MediaThumbnail;
import com.circleup.media_service.entity.OutboxEvent;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.StorageUsage;
import com.circleup.media_service.entity.ThumbnailStatus;
import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.InvalidUploadStateException;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.exception.StorageQuotaExceededException;
import com.circleup.media_service.repository.AlbumItemRepository;
import com.circleup.media_service.repository.AlbumRepository;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "media.processing.scheduler-enabled=false",
    "media.upload.cleanup-enabled=false"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MediaManagementPersistenceIntegrationTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private UploadSessionService uploadSessionService;

    @Autowired
    private UploadCompletionService uploadCompletionService;

    @Autowired
    private MediaProcessingWorker processingWorker;

    @Autowired
    private MediaRetrievalService retrievalService;

    @Autowired
    private MediaManagementService mediaManagementService;

    @Autowired
    private AlbumService albumService;

    @Autowired
    private StorageQuotaService storageQuotaService;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private MediaThumbnailRepository mediaThumbnailRepository;

    @Autowired
    private UploadSessionRepository uploadSessionRepository;

    @MockitoSpyBean
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private AlbumRepository albumRepository;

    @Autowired
    private AlbumItemRepository albumItemRepository;

    @Autowired
    private StorageUsageRepository storageUsageRepository;

    @Autowired
    private MediaAuditLogRepository mediaAuditLogRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

    @MockitoBean
    private MinioStorageService minioStorageService;

    @MockitoBean
    private ClamAvScanService clamAvScanService;

    private MockMvc mockMvc;
    private final List<String> groupsToCleanup = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
    }

    @AfterEach
    void cleanupTestRecords() {
        Mockito.reset(groupAuthorizationClient, minioStorageService, clamAvScanService, outboxEventRepository);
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
                        outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                                "MEDIA_ASSET", asset.getId()));
                uploadSessionRepository.deleteAll(
                        uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(asset.getId()));
            }
            mediaAssetRepository.deleteAll(assets);
            storageUsageRepository.findByGroupId(groupId).ifPresent(storageUsageRepository::delete);
        }
        groupsToCleanup.clear();
    }

    @Test
    void updatesCaptionForReadyAssetByUploaderAndRejectsNonOwnerOverlongAndIneligibleAssets() throws Exception {
        String groupId = newTestGroup("it-mgmt-patch");
        String owner = "uploader-1";
        String otherMember = "member-2";
        byte[] png = createPng(320, 240);
        MediaAsset readyAsset = createReadyAsset(groupId, owner, "sunset.png", png);

        doNothing().when(groupAuthorizationClient).verifyWritePermission(groupId, owner);
        doNothing().when(groupAuthorizationClient).verifyWritePermission(groupId, otherMember);
        doNothing().when(groupAuthorizationClient).verifyReadPermission(groupId, owner);

        // Uploader updates caption successfully via PATCH HTTP endpoint
        mockMvc.perform(patch("/api/v1/media/{mediaId}", readyAsset.getId())
                        .with(jwt().jwt(t -> t.subject(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caption\":\"  Golden hour over lake  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.caption").value("Golden hour over lake"));

        MediaAsset updated = mediaAssetRepository.findById(readyAsset.getId()).orElseThrow();
        assertThat(updated.getCaption()).isEqualTo("Golden hour over lake");
        assertThat(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(groupId))
                .extracting(MediaAuditLog::getAction)
                .contains("MEDIA_METADATA_UPDATED");

        // Another group member (not uploader) is forbidden even with group write permission
        mockMvc.perform(patch("/api/v1/media/{mediaId}", readyAsset.getId())
                        .with(jwt().jwt(t -> t.subject(otherMember)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caption\":\"Hijacked\"}"))
                .andExpect(status().isForbidden());
        assertThat(mediaAssetRepository.findById(readyAsset.getId()).orElseThrow().getCaption())
                .isEqualTo("Golden hour over lake");

        // Caption > 500 chars rejected (400)
        mockMvc.perform(patch("/api/v1/media/{mediaId}", readyAsset.getId())
                        .with(jwt().jwt(t -> t.subject(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caption\":\"" + "x".repeat(501) + "\"}"))
                .andExpect(status().isBadRequest());

        // Non-READY (PENDING_UPLOAD) asset rejected (409)
        UploadIntentResponse pending = createIntent(groupId, owner, "pending.png", "image/png", 1024L);
        assertThatThrownBy(() -> mediaManagementService.updateMetadata(
                pending.mediaAssetId(), owner, new UpdateMediaMetadataRequest("Too early")))
                .isInstanceOf(InvalidUploadStateException.class);
    }

    @Test
    void softDeletesMediaReleasesQuotaOnceClearsAlbumsHidesFromGalleryAndDeletesStoragePostCommit() throws Exception {
        String groupId = newTestGroup("it-mgmt-del");
        String owner = "uploader-del";
        String otherMember = "other-member";
        byte[] png = createPng(400, 300);

        MediaAsset asset1 = createReadyAsset(groupId, owner, "first.png", png);
        MediaAsset asset2 = createReadyAsset(groupId, owner, "second.png", png);

        doNothing().when(groupAuthorizationClient).verifyReadPermission(eq(groupId), anyString());
        doNothing().when(groupAuthorizationClient).verifyWritePermission(eq(groupId), anyString());
        doThrow(new GroupAccessDeniedException("Denied"))
                .when(groupAuthorizationClient).verifyWritePermission(groupId, "outsider");

        AlbumResponse albumResp = albumService.createAlbum(
                groupId, owner, new CreateAlbumRequest("Trip Album", "Photos"));
        albumService.addMediaToAlbum(albumResp.albumId(), owner, new AddAlbumItemRequest(asset1.getId()));
        albumService.addMediaToAlbum(albumResp.albumId(), owner, new AddAlbumItemRequest(asset2.getId()));

        Album album = albumRepository.findById(albumResp.albumId()).orElseThrow();
        album.setCoverMedia(asset1);
        albumRepository.saveAndFlush(album);

        List<MediaThumbnail> thumbs = mediaThumbnailRepository.findByMediaAssetId(asset1.getId());
        assertThat(thumbs).hasSize(3);

        StorageUsageResponse usageBefore = storageQuotaService.getGroupStorageUsage(groupId, owner);
        assertThat(usageBefore.usedBytes()).isEqualTo(png.length * 2L);
        assertThat(usageBefore.assetCount()).isEqualTo(2);

        // Unauthorized user rejected (401)
        mockMvc.perform(delete("/api/v1/media/{mediaId}", asset1.getId())
                        .header("X-User-Id", owner))
                .andExpect(status().isUnauthorized());

        // Group write denied rejected (403)
        mockMvc.perform(delete("/api/v1/media/{mediaId}", asset1.getId())
                        .with(jwt().jwt(t -> t.subject("outsider"))))
                .andExpect(status().isForbidden());

        // Non-owner group member rejected (403)
        mockMvc.perform(delete("/api/v1/media/{mediaId}", asset1.getId())
                        .with(jwt().jwt(t -> t.subject(otherMember))))
                .andExpect(status().isForbidden());

        // Owner soft-deletes asset1 via DELETE endpoint -> 204
        mockMvc.perform(delete("/api/v1/media/{mediaId}", asset1.getId())
                        .with(jwt().jwt(t -> t.subject(owner))))
                .andExpect(status().isNoContent());

        // Verify DB row preserved with DELETED status and deleted_at
        MediaAsset softDeleted = mediaAssetRepository.findById(asset1.getId()).orElseThrow();
        assertThat(softDeleted.getStatus()).isEqualTo(MediaStatus.DELETED);
        assertThat(softDeleted.getDeletedAt()).isNotNull();

        // Verify quota released exactly for asset1 while asset2 remains committed
        StorageUsageResponse usageAfterFirst = storageQuotaService.getGroupStorageUsage(groupId, owner);
        assertThat(usageAfterFirst.usedBytes()).isEqualTo(png.length);
        assertThat(usageAfterFirst.assetCount()).isEqualTo(1);

        // Verify album item removed and cover_media_id cleared while asset2 remains
        Album refreshedAlbum = albumRepository.findById(albumResp.albumId()).orElseThrow();
        assertThat(refreshedAlbum.getCoverMedia()).isNull();
        AlbumDetailResponse albumDetail = albumService.getAlbumDetails(albumResp.albumId(), owner, 0, 20);
        assertThat(albumDetail.items()).extracting(i -> i.mediaAssetId()).containsExactly(asset2.getId());

        // Verify gallery & detail retrieval hide asset1 and preserve asset2
        MediaGalleryResponse gallery = retrievalService.getGroupGallery(groupId, owner, 0, 20);
        assertThat(gallery.items()).extracting(i -> i.mediaAssetId()).containsExactly(asset2.getId());
        assertThatThrownBy(() -> retrievalService.getMediaDetails(asset1.getId(), owner))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> mediaManagementService.updateMetadata(
                asset1.getId(), owner, new UpdateMediaMetadataRequest("After delete")))
                .isInstanceOf(ResourceNotFoundException.class);

        // Verify original and all thumbnails deleted from MinIO once
        verify(minioStorageService).deleteObject(asset1.getObjectKey());
        for (MediaThumbnail thumb : thumbs) {
            verify(minioStorageService).deleteObject(thumb.getObjectKey());
        }

        // Repeated DELETE is idempotent (204) and does NOT release quota twice or emit duplicate audit
        mockMvc.perform(delete("/api/v1/media/{mediaId}", asset1.getId())
                        .with(jwt().jwt(t -> t.subject(owner))))
                .andExpect(status().isNoContent());

        StorageUsageResponse usageAfterRepeat = storageQuotaService.getGroupStorageUsage(groupId, owner);
        assertThat(usageAfterRepeat.usedBytes()).isEqualTo(png.length);
        assertThat(usageAfterRepeat.assetCount()).isEqualTo(1);
        verify(minioStorageService, times(1)).deleteObject(asset1.getObjectKey());

        long deleteAuditCount = mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(groupId)
                .stream()
                .filter(log -> "MEDIA_DELETED".equals(log.getAction()) && asset1.getId().equals(log.getTargetId()))
                .count();
        assertThat(deleteAuditCount).isEqualTo(1);

        List<OutboxEvent> deletedOutboxEvents = outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("MEDIA_ASSET", asset1.getId())
                .stream()
                .filter(evt -> "MEDIA_DELETED".equals(evt.getEventType()))
                .toList();
        assertThat(deletedOutboxEvents).hasSize(1);
        OutboxEvent deletedEvent = deletedOutboxEvents.getFirst();
        assertThat(deletedEvent.getPublishedAt()).isNull();
        assertThat(deletedEvent.getCorrelationId()).isNotBlank();
        assertThat(deletedEvent.getPayload())
                .doesNotContain(asset1.getObjectKey())
                .doesNotContain("circleup-media");
        JsonNode deletedPayload = objectMapper.readTree(deletedEvent.getPayload());
        assertThat(deletedPayload.get("eventType").asString()).isEqualTo("MEDIA_DELETED");
        assertThat(deletedPayload.get("mediaAssetId").asString()).isEqualTo(asset1.getId().toString());
        assertThat(deletedPayload.get("groupId").asString()).isEqualTo(groupId);
        assertThat(deletedPayload.get("uploadedBy").asString()).isEqualTo(owner);
        assertThat(deletedPayload.get("status").asString()).isEqualTo("DELETED");
        assertThat(deletedPayload.get("sizeBytes").asLong()).isEqualTo(png.length);
        assertThat(deletedPayload.get("reason").asString()).isEqualTo("Deleted by uploader");
        assertThat(deletedPayload.get("occurredAt").asString()).isNotBlank();
    }

    @Test
    void rollsBackDeletionQuotaAlbumsAndAuditLogWhenOutboxSaveFails() throws Exception {
        String groupId = newTestGroup("it-mgmt-outbox-rb");
        String owner = "uploader-rb";
        byte[] png = createPng(320, 240);
        MediaAsset asset = createReadyAsset(groupId, owner, "rb-delete.png", png);

        doNothing().when(groupAuthorizationClient).verifyReadPermission(groupId, owner);
        doNothing().when(groupAuthorizationClient).verifyWritePermission(groupId, owner);

        AlbumResponse albumResp = albumService.createAlbum(
                groupId, owner, new CreateAlbumRequest("Rollback Album", "Keep intact"));
        albumService.addMediaToAlbum(albumResp.albumId(), owner, new AddAlbumItemRequest(asset.getId()));
        Album album = albumRepository.findById(albumResp.albumId()).orElseThrow();
        album.setCoverMedia(asset);
        albumRepository.saveAndFlush(album);

        doThrow(new DataAccessResourceFailureException("Simulated outbox failure"))
                .when(outboxEventRepository).save(any(OutboxEvent.class));

        assertThatThrownBy(() -> mediaManagementService.deleteMedia(asset.getId(), owner))
                .isInstanceOf(DataAccessResourceFailureException.class);

        MediaAsset intact = mediaAssetRepository.findById(asset.getId()).orElseThrow();
        assertThat(intact.getStatus()).isEqualTo(MediaStatus.READY);
        assertThat(intact.getDeletedAt()).isNull();

        StorageUsageResponse usage = storageQuotaService.getGroupStorageUsage(groupId, owner);
        assertThat(usage.usedBytes()).isEqualTo(png.length);
        assertThat(usage.assetCount()).isEqualTo(1);

        Album intactAlbum = albumRepository.findById(albumResp.albumId()).orElseThrow();
        assertThat(intactAlbum.getCoverMedia()).isNotNull();
        assertThat(albumService.getAlbumDetails(albumResp.albumId(), owner, 0, 20).items()).hasSize(1);

        assertThat(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(groupId)
                .stream()
                .filter(log -> "MEDIA_DELETED".equals(log.getAction()) && asset.getId().equals(log.getTargetId()))
                .count()).isZero();
        assertThat(outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("MEDIA_ASSET", asset.getId())
                .stream()
                .filter(evt -> "MEDIA_DELETED".equals(evt.getEventType()))
                .count()).isZero();

        verify(minioStorageService, never()).deleteObject(asset.getObjectKey());
    }

    @Test
    void preservesCommittedDeletionAndQuotaWhenMinioCleanupFailsAndHandlesConcurrentDeletesSafely() throws Exception {
        String groupId = newTestGroup("it-mgmt-fail");
        String owner = "uploader-conc";
        byte[] png = createPng(256, 256);

        MediaAsset asset = createReadyAsset(groupId, owner, "cleanup-fail.png", png);
        doNothing().when(groupAuthorizationClient).verifyReadPermission(groupId, owner);
        doNothing().when(groupAuthorizationClient).verifyWritePermission(groupId, owner);
        doThrow(new StorageException("MinIO unavailable"))
                .when(minioStorageService).deleteObject(asset.getObjectKey());

        // MinIO cleanup failure must NOT reverse committed DB soft deletion or quota release
        mediaManagementService.deleteMedia(asset.getId(), owner);

        MediaAsset deleted = mediaAssetRepository.findById(asset.getId()).orElseThrow();
        assertThat(deleted.getStatus()).isEqualTo(MediaStatus.DELETED);
        assertThat(deleted.getDeletedAt()).isNotNull();

        StorageUsageResponse usage = storageQuotaService.getGroupStorageUsage(groupId, owner);
        assertThat(usage.usedBytes()).isZero();
        assertThat(usage.assetCount()).isZero();
        assertThat(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(groupId))
                .extracting(MediaAuditLog::getAction)
                .contains("MEDIA_DELETED", "DELETED_OBJECT_CLEANUP_FAILED");

        // Concurrent delete race: second asset soft-deleted by 2 threads simultaneously + quota reuse check
        Mockito.reset(minioStorageService);
        MediaAsset assetRace = createReadyAsset(groupId, owner, "race.png", png);
        StorageUsage tight = storageUsageRepository.findByGroupId(groupId).orElseThrow();
        tight.setQuotaLimitBytes((long) png.length);
        storageUsageRepository.saveAndFlush(tight);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 2; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    mediaManagementService.deleteMedia(assetRace.getId(), owner);
                    return null;
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        }

        StorageUsage afterConcurrentDelete = storageUsageRepository.findByGroupId(groupId).orElseThrow();
        assertThat(afterConcurrentDelete.getUsedBytes()).isZero();
        assertThat(afterConcurrentDelete.getAssetCount()).isZero();
        verify(minioStorageService, times(1)).deleteObject(assetRace.getObjectKey());
        assertThat(outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("MEDIA_ASSET", assetRace.getId())
                .stream()
                .filter(evt -> "MEDIA_DELETED".equals(evt.getEventType()))
                .count()).isEqualTo(1);

        // Released quota is usable again immediately
        UploadIntentResponse newUpload = createIntent(groupId, owner, "reused.png", "image/png", png.length);
        assertThat(newUpload.mediaAssetId()).isNotNull();
        assertThatThrownBy(() -> createIntent(groupId, owner, "overflow.png", "image/png", 100L))
                .isInstanceOf(StorageQuotaExceededException.class);
    }

    private MediaAsset createReadyAsset(String groupId, String actor, String filename, byte[] pngBytes) {
        UploadIntentResponse intent = createIntent(groupId, actor, filename, "image/png", pngBytes.length);
        MediaAsset pending = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
        when(minioStorageService.statObject(pending.getObjectKey()))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(
                        (long) pngBytes.length, "image/png", "\"etag\"", null));
        uploadCompletionService.completeUpload(pending.getId(), actor, null);

        when(minioStorageService.downloadObject(pending.getObjectKey()))
                .thenReturn(new ByteArrayInputStream(pngBytes));
        when(clamAvScanService.scan(any(InputStream.class)))
                .thenReturn(ClamAvScanResult.clean(4));
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/thumbnails/" + pending.getId()))
                .thenAnswer(inv -> "groups/" + groupId + "/thumbnails/" + pending.getId() + "/" + UUID.randomUUID());

        assertThat(processingWorker.processPendingBatch()).isEqualTo(1);
        return mediaAssetRepository.findById(pending.getId()).orElseThrow();
    }

    private UploadIntentResponse createIntent(
            String groupId, String actor, String filename, String mime, long sizeBytes
    ) {
        String key = "groups/" + groupId + "/originals/" + UUID.randomUUID();
        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, actor);
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/originals")).thenReturn(key);
        when(minioStorageService.generatePresignedPostUpload(
                eq(key), eq(mime), eq(1L), eq(ImageValidationService.MAX_FILE_SIZE_BYTES), any(Duration.class)))
                .thenReturn(new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media",
                        Map.of("key", key, "Content-Type", mime, "policy", "p", "x-amz-signature", "s")
                ));
        return uploadSessionService.createUploadIntent(
                groupId, actor, new CreateUploadIntentRequest(filename, mime, sizeBytes, "Initial caption"));
    }

    private String newTestGroup(String prefix) {
        String id = prefix + "-" + UUID.randomUUID();
        groupsToCleanup.add(id);
        return id;
    }

    private byte[] createPng(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.CYAN);
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
