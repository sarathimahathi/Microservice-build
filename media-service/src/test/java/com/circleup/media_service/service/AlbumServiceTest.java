package com.circleup.media_service.service;

import com.circleup.media_service.dto.AddAlbumItemRequest;
import com.circleup.media_service.dto.AlbumDetailResponse;
import com.circleup.media_service.dto.AlbumItemResponse;
import com.circleup.media_service.dto.AlbumListResponse;
import com.circleup.media_service.dto.AlbumResponse;
import com.circleup.media_service.dto.CreateAlbumRequest;
import com.circleup.media_service.entity.Album;
import com.circleup.media_service.entity.AlbumItem;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.MediaThumbnail;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.ThumbnailStatus;
import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.exception.AuthenticationRequiredException;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.DuplicateResourceException;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.InvalidUploadStateException;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.repository.AlbumItemRepository;
import com.circleup.media_service.repository.AlbumRepository;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AlbumServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");

    @Mock
    private AlbumRepository albumRepository;

    @Mock
    private AlbumItemRepository albumItemRepository;

    @Mock
    private MediaAssetRepository mediaAssetRepository;

    @Mock
    private MediaThumbnailRepository mediaThumbnailRepository;

    @Mock
    private MediaAuditLogRepository mediaAuditLogRepository;

    @Mock
    private GroupAuthorizationClient groupAuthorizationClient;

    private AlbumService albumService;

    @BeforeEach
    void setUp() {
        albumService = new AlbumService(
                albumRepository,
                albumItemRepository,
                mediaAssetRepository,
                mediaThumbnailRepository,
                mediaAuditLogRepository,
                groupAuthorizationClient,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void createsAlbumForAuthorizedWriterUsingVerifiedActor() {
        UUID albumId = UUID.randomUUID();
        doNothing().when(groupAuthorizationClient).verifyWritePermission("group-1", "actor-1");
        when(albumRepository.existsByGroupIdAndName("group-1", "Weekend Trip")).thenReturn(false);
        when(albumRepository.saveAndFlush(any(Album.class))).thenAnswer(inv -> {
            Album saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", albumId);
            return saved;
        });

        AlbumResponse response = albumService.createAlbum(
                "group-1",
                "actor-1",
                new CreateAlbumRequest("  Weekend Trip  ", "  Photos from Goan coast  ")
        );

        assertThat(response.albumId()).isEqualTo(albumId);
        assertThat(response.groupId()).isEqualTo("group-1");
        assertThat(response.name()).isEqualTo("Weekend Trip");
        assertThat(response.description()).isEqualTo("Photos from Goan coast");
        assertThat(response.createdBy()).isEqualTo("actor-1");
        assertThat(response.mediaCount()).isZero();
        assertThat(response.createdAt()).isEqualTo(NOW);
        verify(mediaAuditLogRepository).save(any(MediaAuditLog.class));
    }

    @Test
    void translatesConcurrentUniqueAlbumNameConstraintToDuplicateResourceException() {
        doNothing().when(groupAuthorizationClient).verifyWritePermission("group-1", "actor-1");
        when(albumRepository.existsByGroupIdAndName("group-1", "Trips")).thenReturn(false);
        ConstraintViolationException cve = new ConstraintViolationException(
                "duplicate",
                new SQLException("duplicate key"),
                "uq_albums_group_name"
        );
        when(albumRepository.saveAndFlush(any(Album.class)))
                .thenThrow(new DataIntegrityViolationException("constraint", cve));

        assertThatThrownBy(() -> albumService.createAlbum("group-1", "actor-1", new CreateAlbumRequest("Trips", null)))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("already exists");
    }

    @Test
    void validatesInputBoundsAndControlCharacters() {
        assertThatThrownBy(() -> albumService.createAlbum("group-1", " ", new CreateAlbumRequest("A", null)))
                .isInstanceOf(AuthenticationRequiredException.class);
        assertThatThrownBy(() -> albumService.createAlbum("bad/group", "actor-1", new CreateAlbumRequest("A", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> albumService.createAlbum("group-1", "actor-1", new CreateAlbumRequest("Bad\nName", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> albumService.createAlbum("group-1", "actor-1", new CreateAlbumRequest("A".repeat(121), null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> albumService.createAlbum("group-1", "actor-1", new CreateAlbumRequest("Valid", "D".repeat(501))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> albumService.listGroupAlbums("group-1", "actor-1", -1, 20))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> albumService.listGroupAlbums("group-1", "actor-1", 0, 51))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void listsGroupAlbumsWithBatchVisibleCountsAvoidingNPlusOne() {
        UUID album1Id = UUID.randomUUID();
        UUID album2Id = UUID.randomUUID();
        Album album1 = buildAlbum(album1Id, "group-1", "Newest", NOW);
        Album album2 = buildAlbum(album2Id, "group-1", "Older", NOW.minusSeconds(60));

        doNothing().when(groupAuthorizationClient).verifyReadPermission("group-1", "actor-1");
        when(albumRepository.findGroupAlbumsPage("group-1", PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(album1, album2), PageRequest.of(0, 20), 2));
        when(albumItemRepository.countVisibleItemsByAlbumIds(
                List.of(album1Id, album2Id),
                MediaStatus.READY,
                ScanStatus.CLEAN
        )).thenReturn(List.<Object[]>of(new Object[]{album1Id, 3L}));

        AlbumListResponse list = albumService.listGroupAlbums("group-1", "actor-1", 0, 20);

        assertThat(list.albums()).hasSize(2);
        assertThat(list.albums().get(0).mediaCount()).isEqualTo(3L);
        assertThat(list.albums().get(1).mediaCount()).isZero();
        verify(albumItemRepository).countVisibleItemsByAlbumIds(
                List.of(album1Id, album2Id),
                MediaStatus.READY,
                ScanStatus.CLEAN
        );
    }

    @Test
    void returnsAlbumDetailsWithReadyThumbnails() {
        UUID albumId = UUID.randomUUID();
        UUID assetId = UUID.randomUUID();
        Album album = buildAlbum(albumId, "group-1", "Summer", NOW);
        MediaAsset asset = buildAsset(assetId, "group-1", MediaStatus.READY, ScanStatus.CLEAN);
        AlbumItem item = buildItem(UUID.randomUUID(), album, asset);
        MediaThumbnail thumb = buildThumbnail(asset, ThumbnailVariant.MEDIUM, ThumbnailStatus.READY);

        doNothing().when(groupAuthorizationClient).verifyReadPermission("group-1", "actor-1");
        when(albumRepository.findById(albumId)).thenReturn(Optional.of(album));
        when(albumItemRepository.findVisibleItemsByAlbumId(albumId, MediaStatus.READY, ScanStatus.CLEAN, PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(item), PageRequest.of(0, 20), 1));
        when(mediaThumbnailRepository.findByMediaAssetIdInAndStatus(List.of(assetId), ThumbnailStatus.READY))
                .thenReturn(List.of(thumb));

        AlbumDetailResponse detail = albumService.getAlbumDetails(albumId, "actor-1", 0, 20);

        assertThat(detail.albumId()).isEqualTo(albumId);
        assertThat(detail.items()).hasSize(1);
        assertThat(detail.items().get(0).mediaAssetId()).isEqualTo(assetId);
        assertThat(detail.items().get(0).availableThumbnailVariants()).containsExactly(ThumbnailVariant.MEDIUM);
    }

    @Test
    void rejectsAddingCrossGroupNonEligibleOrDuplicateMedia() {
        UUID albumId = UUID.randomUUID();
        UUID otherGroupMediaId = UUID.randomUUID();
        UUID pendingMediaId = UUID.randomUUID();
        UUID infectedMediaId = UUID.randomUUID();
        UUID readyMediaId = UUID.randomUUID();

        Album album = buildAlbum(albumId, "group-1", "Summer", NOW);
        MediaAsset otherGroupAsset = buildAsset(otherGroupMediaId, "group-2", MediaStatus.READY, ScanStatus.CLEAN);
        MediaAsset pendingAsset = buildAsset(pendingMediaId, "group-1", MediaStatus.PENDING_UPLOAD, ScanStatus.PENDING);
        MediaAsset infectedAsset = buildAsset(infectedMediaId, "group-1", MediaStatus.READY, ScanStatus.INFECTED);
        MediaAsset readyAsset = buildAsset(readyMediaId, "group-1", MediaStatus.READY, ScanStatus.CLEAN);

        doNothing().when(groupAuthorizationClient).verifyWritePermission("group-1", "actor-1");
        when(albumRepository.findById(albumId)).thenReturn(Optional.of(album));
        when(albumRepository.findByIdForUpdate(albumId)).thenReturn(Optional.of(album));

        when(mediaAssetRepository.findById(otherGroupMediaId)).thenReturn(Optional.of(otherGroupAsset));
        assertThatThrownBy(() -> albumService.addMediaToAlbum(albumId, "actor-1", new AddAlbumItemRequest(otherGroupMediaId)))
                .isInstanceOf(ResourceNotFoundException.class);

        when(mediaAssetRepository.findById(pendingMediaId)).thenReturn(Optional.of(pendingAsset));
        assertThatThrownBy(() -> albumService.addMediaToAlbum(albumId, "actor-1", new AddAlbumItemRequest(pendingMediaId)))
                .isInstanceOf(InvalidUploadStateException.class);

        when(mediaAssetRepository.findById(infectedMediaId)).thenReturn(Optional.of(infectedAsset));
        assertThatThrownBy(() -> albumService.addMediaToAlbum(albumId, "actor-1", new AddAlbumItemRequest(infectedMediaId)))
                .isInstanceOf(InvalidUploadStateException.class);

        when(mediaAssetRepository.findById(readyMediaId)).thenReturn(Optional.of(readyAsset));
        when(albumItemRepository.existsByAlbumIdAndMediaAssetId(albumId, readyMediaId)).thenReturn(true);
        assertThatThrownBy(() -> albumService.addMediaToAlbum(albumId, "actor-1", new AddAlbumItemRequest(readyMediaId)))
                .isInstanceOf(DuplicateResourceException.class);
    }

    @Test
    void addsRemovesAndDeletesAlbumWithoutDeletingMediaAssets() {
        UUID albumId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        Album album = buildAlbum(albumId, "group-1", "Moments", NOW);
        MediaAsset asset = buildAsset(mediaId, "group-1", MediaStatus.READY, ScanStatus.CLEAN);
        AlbumItem item = buildItem(UUID.randomUUID(), album, asset);

        doNothing().when(groupAuthorizationClient).verifyWritePermission("group-1", "actor-1");
        when(albumRepository.findById(albumId)).thenReturn(Optional.of(album));
        when(albumRepository.findByIdForUpdate(albumId)).thenReturn(Optional.of(album));
        when(mediaAssetRepository.findById(mediaId)).thenReturn(Optional.of(asset));
        when(albumItemRepository.existsByAlbumIdAndMediaAssetId(albumId, mediaId)).thenReturn(false);
        when(albumItemRepository.saveAndFlush(any(AlbumItem.class))).thenReturn(item);
        when(mediaThumbnailRepository.findByMediaAssetIdInAndStatus(List.of(mediaId), ThumbnailStatus.READY))
                .thenReturn(List.of());

        AlbumItemResponse added = albumService.addMediaToAlbum(albumId, "actor-1", new AddAlbumItemRequest(mediaId));
        assertThat(added.mediaAssetId()).isEqualTo(mediaId);

        when(albumItemRepository.findByAlbumIdAndMediaAssetId(albumId, mediaId)).thenReturn(Optional.of(item));
        albumService.removeMediaFromAlbum(albumId, mediaId, "actor-1");
        verify(albumItemRepository).delete(item);
        verify(mediaAssetRepository, never()).delete(any());

        albumService.deleteAlbum(albumId, "actor-1");
        verify(albumItemRepository).deleteByAlbumId(albumId);
        verify(albumRepository).delete(album);
        verify(mediaAssetRepository, never()).deleteById(any());
        verify(mediaAssetRepository, never()).deleteAll(any());
    }

    @Test
    void failsClosedWhenAuthorizationFailsOrServiceUnavailable() {
        UUID albumId = UUID.randomUUID();
        Album album = buildAlbum(albumId, "group-1", "Locked", NOW);
        when(albumRepository.findById(albumId)).thenReturn(Optional.of(album));

        doThrow(new GroupAccessDeniedException("Forbidden"))
                .when(groupAuthorizationClient).verifyWritePermission("group-1", "outsider");
        assertThatThrownBy(() -> albumService.deleteAlbum(albumId, "outsider"))
                .isInstanceOf(GroupAccessDeniedException.class);

        doThrow(new AuthorizationServiceException("Unavailable"))
                .when(groupAuthorizationClient).verifyReadPermission("group-1", "actor-1");
        assertThatThrownBy(() -> albumService.getAlbumDetails(albumId, "actor-1", 0, 20))
                .isInstanceOf(AuthorizationServiceException.class);

        verify(albumRepository, never()).findByIdForUpdate(eq(albumId));
    }

    private Album buildAlbum(UUID id, String groupId, String name, Instant createdAt) {
        Album album = new Album();
        ReflectionTestUtils.setField(album, "id", id);
        album.setGroupId(groupId);
        album.setName(name);
        album.setDescription("Desc");
        album.setCreatedBy("actor-1");
        album.setCreatedAt(createdAt);
        album.setUpdatedAt(createdAt);
        return album;
    }

    private MediaAsset buildAsset(UUID id, String groupId, MediaStatus status, ScanStatus scanStatus) {
        MediaAsset asset = new MediaAsset();
        ReflectionTestUtils.setField(asset, "id", id);
        asset.setGroupId(groupId);
        asset.setUploadedBy("uploader-1");
        asset.setObjectKey("groups/" + groupId + "/originals/" + id);
        asset.setBucketName("circleup-media");
        asset.setOriginalFilename("photo.png");
        asset.setContentType("image/png");
        asset.setSizeBytes(4096L);
        asset.setWidth(800);
        asset.setHeight(600);
        asset.setStatus(status);
        asset.setScanStatus(scanStatus);
        asset.setCreatedAt(NOW);
        asset.setUpdatedAt(NOW);
        return asset;
    }

    private AlbumItem buildItem(UUID id, Album album, MediaAsset asset) {
        AlbumItem item = new AlbumItem();
        ReflectionTestUtils.setField(item, "id", id);
        item.setAlbum(album);
        item.setMediaAsset(asset);
        item.setAddedBy("actor-1");
        item.setSortOrder(0);
        item.setCreatedAt(NOW);
        return item;
    }

    private MediaThumbnail buildThumbnail(MediaAsset asset, ThumbnailVariant variant, ThumbnailStatus status) {
        MediaThumbnail thumb = new MediaThumbnail();
        thumb.setMediaAsset(asset);
        thumb.setVariant(variant);
        thumb.setObjectKey("groups/group-1/thumbnails/" + asset.getId() + "/" + variant.name().toLowerCase());
        thumb.setBucketName("circleup-media");
        thumb.setContentType("image/png");
        thumb.setWidth(400);
        thumb.setHeight(300);
        thumb.setSizeBytes(2048L);
        thumb.setStatus(status);
        return thumb;
    }
}
