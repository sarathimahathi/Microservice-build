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
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.exception.UploadedObjectNotFoundException;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MediaRetrievalServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-24T10:00:00Z");

    @Mock
    private MediaAssetRepository mediaAssetRepository;
    @Mock
    private MediaThumbnailRepository mediaThumbnailRepository;
    @Mock
    private MinioStorageService minioStorageService;
    @Mock
    private GroupAuthorizationClient groupAuthorizationClient;

    private MediaRetrievalService retrievalService;

    @BeforeEach
    void setUp() {
        retrievalService = new MediaRetrievalService(
                mediaAssetRepository,
                mediaThumbnailRepository,
                minioStorageService,
                groupAuthorizationClient,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
        lenient().when(minioStorageService.getPresignedUrlExpirySeconds()).thenReturn(300);
    }

    @Test
    void returnsPaginatedGalleryAndBatchLoadsThumbnailsWithoutNPlusOne() throws Exception {
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        MediaAsset asset1 = readyAsset(id1, "group-1", "actor-1", "a.png", FIXED_NOW.minusSeconds(10));
        MediaAsset asset2 = readyAsset(id2, "group-1", "actor-2", "b.png", FIXED_NOW.minusSeconds(20));

        when(mediaAssetRepository.findGalleryPage(
                "group-1", MediaStatus.READY, ScanStatus.CLEAN, PageRequest.of(0, 2)))
                .thenReturn(new PageImpl<>(List.of(asset1, asset2), PageRequest.of(0, 2), 3));

        when(mediaThumbnailRepository.findByMediaAssetIdInAndStatus(List.of(id1, id2), ThumbnailStatus.READY))
                .thenReturn(List.of(
                        readyThumb(asset1, ThumbnailVariant.LARGE, "k/l"),
                        readyThumb(asset1, ThumbnailVariant.SMALL, "k/s")
                ));

        MediaGalleryResponse response = retrievalService.getGroupGallery("group-1", "actor-1", 0, 2);

        assertThat(response.groupId()).isEqualTo("group-1");
        assertThat(response.page()).isZero();
        assertThat(response.size()).isEqualTo(2);
        assertThat(response.totalElements()).isEqualTo(3);
        assertThat(response.totalPages()).isEqualTo(2);
        assertThat(response.hasNext()).isTrue();
        assertThat(response.items()).hasSize(2);
        assertThat(response.items().get(0).availableThumbnailVariants())
                .containsExactly(ThumbnailVariant.SMALL, ThumbnailVariant.LARGE);
        assertThat(response.items().get(1).availableThumbnailVariants()).isEmpty();

        verify(mediaThumbnailRepository).findByMediaAssetIdInAndStatus(anyList(), any());
        verify(mediaThumbnailRepository, never()).findByMediaAssetIdAndStatus(any(), any());
    }

    @Test
    void validatesPaginationBoundsAndGroupAuthorizationBeforeQuerying() {
        assertThatThrownBy(() -> retrievalService.getGroupGallery("group-1", "actor-1", -1, 20))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> retrievalService.getGroupGallery("group-1", "actor-1", 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> retrievalService.getGroupGallery("group-1", "actor-1", 0, 51))
                .isInstanceOf(IllegalArgumentException.class);

        doThrow(new GroupAccessDeniedException("Forbidden"))
                .when(groupAuthorizationClient).verifyReadPermission("group-1", "outsider");
        assertThatThrownBy(() -> retrievalService.getGroupGallery("group-1", "outsider", 0, 20))
                .isInstanceOf(GroupAccessDeniedException.class);

        verifyNoInteractions(mediaAssetRepository);
    }

    @Test
    void returnsMediaDetailsAndRejectsHiddenOrUnauthorizedAccess() throws Exception {
        UUID mediaId = UUID.randomUUID();
        MediaAsset asset = readyAsset(mediaId, "group-1", "actor-1", "photo.png", FIXED_NOW);
        when(mediaAssetRepository.findVisibleById(mediaId, MediaStatus.READY, ScanStatus.CLEAN))
                .thenReturn(Optional.of(asset));
        when(mediaThumbnailRepository.findByMediaAssetIdAndStatus(mediaId, ThumbnailStatus.READY))
                .thenReturn(List.of(readyThumb(asset, ThumbnailVariant.SMALL, "groups/group-1/thumbnails/s")));

        MediaDetailResponse detail = retrievalService.getMediaDetails(mediaId, "actor-1");

        assertThat(detail.mediaAssetId()).isEqualTo(mediaId);
        assertThat(detail.status()).isEqualTo(MediaStatus.READY);
        assertThat(detail.scanStatus()).isEqualTo(ScanStatus.CLEAN);
        assertThat(detail.availableThumbnailVariants()).containsExactly(ThumbnailVariant.SMALL);

        UUID hiddenId = UUID.randomUUID();
        when(mediaAssetRepository.findVisibleById(hiddenId, MediaStatus.READY, ScanStatus.CLEAN))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> retrievalService.getMediaDetails(hiddenId, "actor-1"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void generatesThumbnailUrlsAndSkipsMissingStorageObjectsSafely() throws Exception {
        UUID mediaId = UUID.randomUUID();
        MediaAsset asset = readyAsset(mediaId, "group-1", "actor-1", "photo.png", FIXED_NOW);
        MediaThumbnail small = readyThumb(asset, ThumbnailVariant.SMALL, "groups/group-1/thumbnails/s");
        MediaThumbnail medium = readyThumb(asset, ThumbnailVariant.MEDIUM, "groups/group-1/thumbnails/m");

        when(mediaAssetRepository.findVisibleById(mediaId, MediaStatus.READY, ScanStatus.CLEAN))
                .thenReturn(Optional.of(asset));
        when(mediaThumbnailRepository.findByMediaAssetIdAndStatus(mediaId, ThumbnailStatus.READY))
                .thenReturn(List.of(medium, small));
        when(minioStorageService.objectExists("groups/group-1/thumbnails/s")).thenReturn(true);
        when(minioStorageService.objectExists("groups/group-1/thumbnails/m")).thenReturn(false);
        when(minioStorageService.generatePresignedGetUrl("groups/group-1/thumbnails/s", Duration.ofSeconds(300)))
                .thenReturn("http://localhost:9000/circleup-media/groups/group-1/thumbnails/s?sig=1");

        MediaThumbnailsResponse response = retrievalService.getThumbnailUrls(mediaId, "actor-1");

        assertThat(response.expiresInSeconds()).isEqualTo(300);
        assertThat(response.expiresAt()).isEqualTo(FIXED_NOW.plusSeconds(300));
        assertThat(response.thumbnails()).hasSize(1);
        assertThat(response.thumbnails().getFirst().variant()).isEqualTo(ThumbnailVariant.SMALL);
        assertThat(response.thumbnails().getFirst().url()).contains("sig=1");
        verify(minioStorageService, never())
                .generatePresignedGetUrl("groups/group-1/thumbnails/m", Duration.ofSeconds(300));
    }

    @Test
    void generatesOriginalDownloadUrlAndHandlesMissingOrFailingStorageSafely() throws Exception {
        UUID mediaId = UUID.randomUUID();
        MediaAsset asset = readyAsset(mediaId, "group-1", "actor-1", "photo.png", FIXED_NOW);
        when(mediaAssetRepository.findVisibleById(mediaId, MediaStatus.READY, ScanStatus.CLEAN))
                .thenReturn(Optional.of(asset));

        when(minioStorageService.objectExists(asset.getObjectKey()))
                .thenReturn(true)
                .thenReturn(false)
                .thenThrow(new StorageException("MinIO down"));
        when(minioStorageService.generatePresignedGetUrl(asset.getObjectKey(), Duration.ofSeconds(300)))
                .thenReturn("http://localhost:9000/circleup-media/signed-original");

        MediaDownloadResponse ok = retrievalService.getOriginalDownloadUrl(mediaId, "actor-1");
        assertThat(ok.downloadUrl()).isEqualTo("http://localhost:9000/circleup-media/signed-original");
        assertThat(ok.expiresInSeconds()).isEqualTo(300);
        assertThat(ok.expiresAt()).isEqualTo(FIXED_NOW.plusSeconds(300));

        assertThatThrownBy(() -> retrievalService.getOriginalDownloadUrl(mediaId, "actor-1"))
                .isInstanceOf(UploadedObjectNotFoundException.class);
        assertThatThrownBy(() -> retrievalService.getOriginalDownloadUrl(mediaId, "actor-1"))
                .isInstanceOf(StorageException.class);
    }

    private MediaAsset readyAsset(UUID id, String groupId, String uploadedBy, String filename, Instant createdAt)
            throws Exception {
        MediaAsset asset = new MediaAsset();
        setField(asset, "id", id);
        asset.setGroupId(groupId);
        asset.setUploadedBy(uploadedBy);
        asset.setObjectKey("groups/" + groupId + "/originals/" + id);
        asset.setBucketName("circleup-media");
        asset.setOriginalFilename(filename);
        asset.setContentType("image/png");
        asset.setSizeBytes(4096L);
        asset.setWidth(800);
        asset.setHeight(600);
        asset.setStatus(MediaStatus.READY);
        asset.setScanStatus(ScanStatus.CLEAN);
        asset.setCreatedAt(createdAt);
        asset.setUpdatedAt(createdAt);
        return asset;
    }

    private MediaThumbnail readyThumb(MediaAsset asset, ThumbnailVariant variant, String key) {
        MediaThumbnail thumb = new MediaThumbnail();
        thumb.setMediaAsset(asset);
        thumb.setVariant(variant);
        thumb.setObjectKey(key);
        thumb.setBucketName("circleup-media");
        thumb.setContentType("image/png");
        thumb.setWidth(200);
        thumb.setHeight(150);
        thumb.setSizeBytes(1024L);
        thumb.setStatus(ThumbnailStatus.READY);
        return thumb;
    }

    private void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }
}
