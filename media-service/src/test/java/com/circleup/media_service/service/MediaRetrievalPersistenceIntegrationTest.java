package com.circleup.media_service.service;

import com.circleup.media_service.dto.MediaDetailResponse;
import com.circleup.media_service.dto.MediaDownloadResponse;
import com.circleup.media_service.dto.MediaGalleryResponse;
import com.circleup.media_service.dto.MediaThumbnailsResponse;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.MediaThumbnail;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.ThumbnailStatus;
import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.exception.UploadedObjectNotFoundException;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = "media.processing.scheduler-enabled=false")
class MediaRetrievalPersistenceIntegrationTest {

    @Autowired
    private MediaRetrievalService retrievalService;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private MediaThumbnailRepository mediaThumbnailRepository;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

    @MockitoBean
    private MinioStorageService minioStorageService;

    private String testGroupId;

    @AfterEach
    void cleanupTestRecords() {
        if (testGroupId == null) {
            return;
        }
        List<MediaAsset> allAssets = new ArrayList<>();
        for (MediaStatus status : MediaStatus.values()) {
            allAssets.addAll(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(testGroupId, status));
        }
        for (MediaAsset asset : allAssets) {
            mediaThumbnailRepository.deleteAll(mediaThumbnailRepository.findByMediaAssetId(asset.getId()));
        }
        mediaAssetRepository.deleteAll(allAssets);
    }

    @Test
    void filtersAndPaginatesReadyCleanGalleryAndEnforcesVisibilityAndAuthorizationInPostgres() {
        testGroupId = "it-gal-" + UUID.randomUUID();
        Instant base = Instant.parse("2026-12-24T10:00:00Z");

        MediaAsset readyOldest = persistAsset(testGroupId, "oldest.png", MediaStatus.READY, ScanStatus.CLEAN, base.minusSeconds(30));
        MediaAsset readyMiddle = persistAsset(testGroupId, "middle.png", MediaStatus.READY, ScanStatus.CLEAN, base.minusSeconds(20));
        MediaAsset readyNewest = persistAsset(testGroupId, "newest.png", MediaStatus.READY, ScanStatus.CLEAN, base.minusSeconds(10));

        MediaAsset pending = persistAsset(testGroupId, "pending.png", MediaStatus.PENDING_UPLOAD, ScanStatus.PENDING, base);
        MediaAsset uploaded = persistAsset(testGroupId, "uploaded.png", MediaStatus.UPLOADED, ScanStatus.PENDING, base);
        MediaAsset processing = persistAsset(testGroupId, "processing.png", MediaStatus.PROCESSING, ScanStatus.SCANNING, base);
        MediaAsset retryable = persistAsset(testGroupId, "retry.png", MediaStatus.FAILED_RETRYABLE, ScanStatus.FAILED, base);
        MediaAsset rejected = persistAsset(testGroupId, "rejected.png", MediaStatus.REJECTED, ScanStatus.PENDING, base);
        MediaAsset infected = persistAsset(testGroupId, "infected.png", MediaStatus.REJECTED, ScanStatus.INFECTED, base);

        MediaThumbnail small = persistThumb(readyNewest, ThumbnailVariant.SMALL, ThumbnailStatus.READY);
        MediaThumbnail medium = persistThumb(readyNewest, ThumbnailVariant.MEDIUM, ThumbnailStatus.FAILED);
        MediaThumbnail large = persistThumb(readyNewest, ThumbnailVariant.LARGE, ThumbnailStatus.READY);

        doNothing().when(groupAuthorizationClient).verifyReadPermission(testGroupId, "member-1");
        doThrow(new GroupAccessDeniedException("Not a member"))
                .when(groupAuthorizationClient).verifyReadPermission(testGroupId, "outsider");

        // Page 0 (newest first, only READY + CLEAN)
        MediaGalleryResponse page0 = retrievalService.getGroupGallery(testGroupId, "member-1", 0, 2);
        assertThat(page0.totalElements()).isEqualTo(3);
        assertThat(page0.totalPages()).isEqualTo(2);
        assertThat(page0.hasNext()).isTrue();
        assertThat(page0.items()).extracting(i -> i.mediaAssetId())
                .containsExactly(readyNewest.getId(), readyMiddle.getId());
        assertThat(page0.items().getFirst().availableThumbnailVariants())
                .containsExactly(ThumbnailVariant.SMALL, ThumbnailVariant.LARGE);

        // Page 1
        MediaGalleryResponse page1 = retrievalService.getGroupGallery(testGroupId, "member-1", 1, 2);
        assertThat(page1.hasNext()).isFalse();
        assertThat(page1.items()).extracting(i -> i.mediaAssetId())
                .containsExactly(readyOldest.getId());

        // Individual details
        MediaDetailResponse detail = retrievalService.getMediaDetails(readyNewest.getId(), "member-1");
        assertThat(detail.originalFilename()).isEqualTo("newest.png");
        assertThat(detail.availableThumbnailVariants())
                .containsExactly(ThumbnailVariant.SMALL, ThumbnailVariant.LARGE);

        // Hidden / non-READY / infected / missing return 404
        for (UUID hiddenId : List.of(
                pending.getId(), uploaded.getId(), processing.getId(),
                retryable.getId(), rejected.getId(), infected.getId(), UUID.randomUUID())) {
            assertThatThrownBy(() -> retrievalService.getMediaDetails(hiddenId, "member-1"))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> retrievalService.getThumbnailUrls(hiddenId, "member-1"))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> retrievalService.getOriginalDownloadUrl(hiddenId, "member-1"))
                    .isInstanceOf(ResourceNotFoundException.class);
        }

        // Group access denial
        assertThatThrownBy(() -> retrievalService.getGroupGallery(testGroupId, "outsider", 0, 20))
                .isInstanceOf(GroupAccessDeniedException.class);
        assertThatThrownBy(() -> retrievalService.getMediaDetails(readyNewest.getId(), "outsider"))
                .isInstanceOf(GroupAccessDeniedException.class);

        // Thumbnail URLs & missing MinIO thumbnail handling (large missing in MinIO, small present)
        when(minioStorageService.getPresignedUrlExpirySeconds()).thenReturn(300);
        when(minioStorageService.objectExists(small.getObjectKey())).thenReturn(true);
        when(minioStorageService.objectExists(large.getObjectKey())).thenReturn(false);
        when(minioStorageService.generatePresignedGetUrl(eq(small.getObjectKey()), any(Duration.class)))
                .thenReturn("http://localhost:9000/signed-small");

        MediaThumbnailsResponse thumbsResp = retrievalService.getThumbnailUrls(readyNewest.getId(), "member-1");
        assertThat(thumbsResp.thumbnails()).hasSize(1);
        assertThat(thumbsResp.thumbnails().getFirst().variant()).isEqualTo(ThumbnailVariant.SMALL);
        assertThat(thumbsResp.thumbnails().getFirst().url()).isEqualTo("http://localhost:9000/signed-small");

        // Original download URL & missing MinIO object handling
        when(minioStorageService.objectExists(readyNewest.getObjectKey()))
                .thenReturn(true)
                .thenReturn(false);
        when(minioStorageService.generatePresignedGetUrl(eq(readyNewest.getObjectKey()), any(Duration.class)))
                .thenReturn("http://localhost:9000/signed-original");

        MediaDownloadResponse downloadResp = retrievalService.getOriginalDownloadUrl(readyNewest.getId(), "member-1");
        assertThat(downloadResp.downloadUrl()).isEqualTo("http://localhost:9000/signed-original");

        assertThatThrownBy(() -> retrievalService.getOriginalDownloadUrl(readyNewest.getId(), "member-1"))
                .isInstanceOf(UploadedObjectNotFoundException.class);
    }

    private MediaAsset persistAsset(
            String groupId, String filename, MediaStatus status, ScanStatus scanStatus, Instant createdAt
    ) {
        MediaAsset asset = new MediaAsset();
        asset.setGroupId(groupId);
        asset.setUploadedBy("member-1");
        asset.setObjectKey("groups/" + groupId + "/originals/" + UUID.randomUUID());
        asset.setBucketName("circleup-media");
        asset.setOriginalFilename(filename);
        asset.setContentType("image/png");
        asset.setSizeBytes(4096L);
        asset.setWidth(800);
        asset.setHeight(600);
        asset.setStatus(status);
        asset.setScanStatus(scanStatus);
        asset.setCreatedAt(createdAt);
        asset.setUpdatedAt(createdAt);
        return mediaAssetRepository.save(asset);
    }

    private MediaThumbnail persistThumb(MediaAsset asset, ThumbnailVariant variant, ThumbnailStatus status) {
        MediaThumbnail thumb = new MediaThumbnail();
        thumb.setMediaAsset(asset);
        thumb.setVariant(variant);
        thumb.setObjectKey("groups/" + asset.getGroupId() + "/thumbnails/" + asset.getId() + "/" + variant.name().toLowerCase());
        thumb.setBucketName("circleup-media");
        thumb.setContentType("image/png");
        thumb.setWidth(200);
        thumb.setHeight(150);
        thumb.setSizeBytes(1024L);
        thumb.setStatus(status);
        return mediaThumbnailRepository.save(thumb);
    }
}
