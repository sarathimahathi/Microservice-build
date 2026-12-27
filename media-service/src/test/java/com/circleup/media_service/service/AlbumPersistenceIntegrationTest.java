package com.circleup.media_service.service;

import com.circleup.media_service.dto.AddAlbumItemRequest;
import com.circleup.media_service.dto.AlbumDetailResponse;
import com.circleup.media_service.dto.AlbumListResponse;
import com.circleup.media_service.dto.AlbumResponse;
import com.circleup.media_service.dto.CreateAlbumRequest;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.MediaThumbnail;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.ThumbnailStatus;
import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.exception.DuplicateResourceException;
import com.circleup.media_service.exception.InvalidUploadStateException;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.repository.AlbumItemRepository;
import com.circleup.media_service.repository.AlbumRepository;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;

@SpringBootTest(properties = "media.processing.scheduler-enabled=false")
class AlbumPersistenceIntegrationTest {

    @Autowired
    private AlbumService albumService;

    @Autowired
    private AlbumRepository albumRepository;

    @Autowired
    private AlbumItemRepository albumItemRepository;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private MediaThumbnailRepository mediaThumbnailRepository;

    @MockitoSpyBean
    private MediaAuditLogRepository mediaAuditLogRepository;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

    private final List<String> groupsToCleanup = new ArrayList<>();

    @AfterEach
    void cleanupTestRecords() {
        Mockito.reset(mediaAuditLogRepository);
        for (String groupId : groupsToCleanup) {
            mediaAuditLogRepository.deleteAll(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(groupId));

            albumRepository.findByGroupIdOrderByCreatedAtDesc(groupId).forEach(album -> {
                albumItemRepository.deleteAll(albumItemRepository.findByAlbumIdOrderBySortOrderAscCreatedAtAsc(album.getId()));
                albumRepository.delete(album);
            });

            List<MediaAsset> assets = new ArrayList<>();
            for (MediaStatus status : MediaStatus.values()) {
                assets.addAll(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(groupId, status));
            }
            for (MediaAsset asset : assets) {
                mediaThumbnailRepository.deleteAll(mediaThumbnailRepository.findByMediaAssetId(asset.getId()));
            }
            mediaAssetRepository.deleteAll(assets);
        }
        groupsToCleanup.clear();
    }

    @Test
    void createsListsPaginatesNewestFirstAndHidesNonReadyOrInfectedMediaInPostgres() {
        String groupId = newTestGroup("it-alb");
        String otherGroupId = newTestGroup("it-alb-other");
        Instant base = Instant.parse("2026-12-24T12:00:00Z");

        doNothing().when(groupAuthorizationClient).verifyWritePermission(groupId, "member-1");
        doNothing().when(groupAuthorizationClient).verifyReadPermission(groupId, "member-1");

        AlbumResponse firstCreated = albumService.createAlbum(groupId, "member-1", new CreateAlbumRequest("Older Album", "First"));
        AlbumResponse secondCreated = albumService.createAlbum(groupId, "member-1", new CreateAlbumRequest("Newer Album", "Second"));

        // Duplicate album name in same group is rejected by DB unique constraint
        assertThatThrownBy(() -> albumService.createAlbum(groupId, "member-1", new CreateAlbumRequest("Newer Album", null)))
                .isInstanceOf(DuplicateResourceException.class);

        MediaAsset readyClean1 = persistAsset(groupId, "ready1.png", MediaStatus.READY, ScanStatus.CLEAN, base);
        MediaAsset readyClean2 = persistAsset(groupId, "ready2.png", MediaStatus.READY, ScanStatus.CLEAN, base.plusSeconds(1));
        MediaAsset pending = persistAsset(groupId, "pending.png", MediaStatus.PENDING_UPLOAD, ScanStatus.PENDING, base);
        MediaAsset infected = persistAsset(groupId, "infected.png", MediaStatus.REJECTED, ScanStatus.INFECTED, base);
        MediaAsset readyInfected = persistAsset(groupId, "ready-inf.png", MediaStatus.READY, ScanStatus.INFECTED, base);
        MediaAsset otherGroupAsset = persistAsset(otherGroupId, "other.png", MediaStatus.READY, ScanStatus.CLEAN, base);

        persistThumb(readyClean1, ThumbnailVariant.SMALL, ThumbnailStatus.READY);

        albumService.addMediaToAlbum(firstCreated.albumId(), "member-1", new AddAlbumItemRequest(readyClean1.getId()));
        albumService.addMediaToAlbum(secondCreated.albumId(), "member-1", new AddAlbumItemRequest(readyClean1.getId()));
        albumService.addMediaToAlbum(secondCreated.albumId(), "member-1", new AddAlbumItemRequest(readyClean2.getId()));

        // Cross-group and non-READY / non-CLEAN assets cannot be added
        assertThatThrownBy(() -> albumService.addMediaToAlbum(
                secondCreated.albumId(), "member-1", new AddAlbumItemRequest(otherGroupAsset.getId())))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> albumService.addMediaToAlbum(
                secondCreated.albumId(), "member-1", new AddAlbumItemRequest(pending.getId())))
                .isInstanceOf(InvalidUploadStateException.class);
        assertThatThrownBy(() -> albumService.addMediaToAlbum(
                secondCreated.albumId(), "member-1", new AddAlbumItemRequest(infected.getId())))
                .isInstanceOf(InvalidUploadStateException.class);
        assertThatThrownBy(() -> albumService.addMediaToAlbum(
                secondCreated.albumId(), "member-1", new AddAlbumItemRequest(readyInfected.getId())))
                .isInstanceOf(InvalidUploadStateException.class);

        // Newest-first pagination
        AlbumListResponse page0 = albumService.listGroupAlbums(groupId, "member-1", 0, 1);
        assertThat(page0.totalElements()).isEqualTo(2);
        assertThat(page0.totalPages()).isEqualTo(2);
        assertThat(page0.hasNext()).isTrue();
        assertThat(page0.albums().get(0).albumId()).isEqualTo(secondCreated.albumId());
        assertThat(page0.albums().get(0).mediaCount()).isEqualTo(2L);

        AlbumListResponse page1 = albumService.listGroupAlbums(groupId, "member-1", 1, 1);
        assertThat(page1.hasNext()).isFalse();
        assertThat(page1.albums().get(0).albumId()).isEqualTo(firstCreated.albumId());
        assertThat(page1.albums().get(0).mediaCount()).isEqualTo(1L);

        // Even if an asset later transitions away from READY+CLEAN, album details never expose it
        readyClean2.setStatus(MediaStatus.REJECTED);
        readyClean2.setScanStatus(ScanStatus.INFECTED);
        mediaAssetRepository.saveAndFlush(readyClean2);

        AlbumDetailResponse detail = albumService.getAlbumDetails(secondCreated.albumId(), "member-1", 0, 20);
        assertThat(detail.totalElements()).isEqualTo(1);
        assertThat(detail.items()).hasSize(1);
        assertThat(detail.items().get(0).mediaAssetId()).isEqualTo(readyClean1.getId());
        assertThat(detail.items().get(0).availableThumbnailVariants()).containsExactly(ThumbnailVariant.SMALL);
    }

    @Test
    void preventsConcurrentDuplicateAdditionsAndPreservesMediaWhenRemovingOrDeletingAlbum() throws Exception {
        String groupId = newTestGroup("it-alb-conc");
        Instant base = Instant.parse("2026-12-24T12:00:00Z");

        doNothing().when(groupAuthorizationClient).verifyWritePermission(groupId, "member-1");
        AlbumResponse album = albumService.createAlbum(groupId, "member-1", new CreateAlbumRequest("Concurrent", null));
        MediaAsset asset = persistAsset(groupId, "conc.png", MediaStatus.READY, ScanStatus.CLEAN, base);

        int threads = 4;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch readyLatch = new CountDownLatch(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    readyLatch.countDown();
                    startLatch.await(5, TimeUnit.SECONDS);
                    try {
                        albumService.addMediaToAlbum(album.albumId(), "member-1", new AddAlbumItemRequest(asset.getId()));
                        return "ADDED";
                    } catch (DuplicateResourceException ex) {
                        return "DUPLICATE";
                    }
                }));
            }
            assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();

            List<String> outcomes = new ArrayList<>();
            for (Future<String> future : futures) {
                outcomes.add(future.get(10, TimeUnit.SECONDS));
            }
            assertThat(outcomes.stream().filter("ADDED"::equals).count()).isEqualTo(1);
            assertThat(outcomes.stream().filter("DUPLICATE"::equals).count()).isEqualTo(threads - 1);
            assertThat(albumItemRepository.findByAlbumIdOrderBySortOrderAscCreatedAtAsc(album.albumId())).hasSize(1);
        } finally {
            executor.shutdownNow();
        }

        // Removing item deletes association only; MediaAsset stays intact
        albumService.removeMediaFromAlbum(album.albumId(), asset.getId(), "member-1");
        assertThat(albumItemRepository.findByAlbumIdAndMediaAssetId(album.albumId(), asset.getId())).isEmpty();
        assertThat(mediaAssetRepository.findById(asset.getId())).isPresent();

        // Deleting missing association fails with 404
        assertThatThrownBy(() -> albumService.removeMediaFromAlbum(album.albumId(), asset.getId(), "member-1"))
                .isInstanceOf(ResourceNotFoundException.class);

        // Re-add then delete album -> album & items deleted, MediaAsset still intact
        albumService.addMediaToAlbum(album.albumId(), "member-1", new AddAlbumItemRequest(asset.getId()));
        albumService.deleteAlbum(album.albumId(), "member-1");

        assertThat(albumRepository.findById(album.albumId())).isEmpty();
        assertThat(albumItemRepository.findByAlbumIdOrderBySortOrderAscCreatedAtAsc(album.albumId())).isEmpty();
        assertThat(mediaAssetRepository.findById(asset.getId())).isPresent();
    }

    @Test
    void rollsBackTransactionWhenAuditPersistenceFails() {
        String groupId = newTestGroup("it-alb-rb");
        Instant base = Instant.parse("2026-12-24T12:00:00Z");

        doNothing().when(groupAuthorizationClient).verifyWritePermission(groupId, "member-1");
        AlbumResponse existing = albumService.createAlbum(groupId, "member-1", new CreateAlbumRequest("KeepMe", null));
        MediaAsset asset = persistAsset(groupId, "rb.png", MediaStatus.READY, ScanStatus.CLEAN, base);

        doAnswer(inv -> {
            MediaAuditLog entry = inv.getArgument(0);
            if ("ALBUM_CREATED".equals(entry.getAction()) && "RolledBack".equals(
                    albumRepository.findByGroupIdOrderByCreatedAtDesc(groupId).stream()
                            .filter(a -> a.getId().equals(entry.getTargetId()))
                            .map(a -> a.getName())
                            .findFirst()
                            .orElse(""))) {
                throw new IllegalStateException("Simulated audit failure");
            }
            if ("ALBUM_ITEM_ADDED".equals(entry.getAction()) && existing.albumId().equals(entry.getTargetId())) {
                throw new IllegalStateException("Simulated item audit failure");
            }
            return inv.callRealMethod();
        }).when(mediaAuditLogRepository).save(any(MediaAuditLog.class));

        try {
            assertThatThrownBy(() -> albumService.createAlbum(groupId, "member-1", new CreateAlbumRequest("RolledBack", null)))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(albumRepository.existsByGroupIdAndName(groupId, "RolledBack")).isFalse();

            assertThatThrownBy(() -> albumService.addMediaToAlbum(
                    existing.albumId(), "member-1", new AddAlbumItemRequest(asset.getId())))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(albumItemRepository.existsByAlbumIdAndMediaAssetId(existing.albumId(), asset.getId())).isFalse();
        } finally {
            Mockito.reset(mediaAuditLogRepository);
        }
    }

    private String newTestGroup(String prefix) {
        String id = prefix + "-" + UUID.randomUUID();
        groupsToCleanup.add(id);
        return id;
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
