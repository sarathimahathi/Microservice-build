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
import com.circleup.media_service.exception.DuplicateResourceException;
import com.circleup.media_service.exception.InvalidUploadStateException;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.repository.AlbumItemRepository;
import com.circleup.media_service.repository.AlbumRepository;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.security.ActorIdentityValidator;
import com.circleup.media_service.security.GroupAuthorizationClient;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages group albums and album-media associations while enforcing group authorization,
 * duplicate prevention, and {@code READY + CLEAN} visibility invariants.
 */
@Service
public class AlbumService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 50;

    private static final Logger log = LoggerFactory.getLogger(AlbumService.class);
    private static final int MAX_GROUP_ID_LENGTH = 100;
    private static final int MAX_ALBUM_NAME_LENGTH = 120;
    private static final int MAX_ALBUM_DESCRIPTION_LENGTH = 500;
    private static final Pattern SAFE_GROUP_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]+$");
    private static final String ALBUM_NAME_UNIQUE_CONSTRAINT = "uq_albums_group_name";
    private static final String ALBUM_ITEM_UNIQUE_CONSTRAINT = "uq_album_items_album_media";

    private final AlbumRepository albumRepository;
    private final AlbumItemRepository albumItemRepository;
    private final MediaAssetRepository mediaAssetRepository;
    private final MediaThumbnailRepository mediaThumbnailRepository;
    private final MediaAuditLogRepository mediaAuditLogRepository;
    private final GroupAuthorizationClient groupAuthorizationClient;
    private final Clock clock;

    public AlbumService(
            AlbumRepository albumRepository,
            AlbumItemRepository albumItemRepository,
            MediaAssetRepository mediaAssetRepository,
            MediaThumbnailRepository mediaThumbnailRepository,
            MediaAuditLogRepository mediaAuditLogRepository,
            GroupAuthorizationClient groupAuthorizationClient,
            Clock clock
    ) {
        this.albumRepository = albumRepository;
        this.albumItemRepository = albumItemRepository;
        this.mediaAssetRepository = mediaAssetRepository;
        this.mediaThumbnailRepository = mediaThumbnailRepository;
        this.mediaAuditLogRepository = mediaAuditLogRepository;
        this.groupAuthorizationClient = groupAuthorizationClient;
        this.clock = clock;
    }

    /**
     * Creates a new album inside a group for an authorized writer.
     */
    @Transactional
    public AlbumResponse createAlbum(String groupId, String actorUserId, CreateAlbumRequest request) {
        String normalizedActorId = ActorIdentityValidator.validateAndNormalize(actorUserId);
        String normalizedGroupId = validateGroupId(groupId);
        if (request == null) {
            throw new IllegalArgumentException("Album request body is required");
        }

        groupAuthorizationClient.verifyWritePermission(normalizedGroupId, normalizedActorId);

        String normalizedName = validateAlbumName(request.name());
        String normalizedDescription = sanitizeOptionalDescription(request.description());

        if (albumRepository.existsByGroupIdAndName(normalizedGroupId, normalizedName)) {
            throw new DuplicateResourceException("An album with this name already exists in the group");
        }

        Instant now = clock.instant();
        Album album = new Album();
        album.setGroupId(normalizedGroupId);
        album.setName(normalizedName);
        album.setDescription(normalizedDescription);
        album.setCreatedBy(normalizedActorId);
        album.setCreatedAt(now);
        album.setUpdatedAt(now);

        Album saved;
        try {
            saved = albumRepository.saveAndFlush(album);
        } catch (DataIntegrityViolationException ex) {
            if (isConstraintViolation(ex, ALBUM_NAME_UNIQUE_CONSTRAINT)) {
                throw new DuplicateResourceException("An album with this name already exists in the group");
            }
            throw ex;
        }

        recordAuditLog(normalizedGroupId, normalizedActorId, "ALBUM_CREATED", "ALBUM", saved.getId(), now);
        log.debug("Created album {} in group {}", saved.getId(), normalizedGroupId);

        return new AlbumResponse(
                saved.getId(),
                saved.getGroupId(),
                saved.getName(),
                saved.getDescription(),
                saved.getCreatedBy(),
                0L,
                saved.getCreatedAt(),
                saved.getUpdatedAt()
        );
    }

    /**
     * Lists albums belonging to a group newest-first, batching visible media counts to avoid N+1 queries.
     */
    @Transactional(readOnly = true)
    public AlbumListResponse listGroupAlbums(String groupId, String actorUserId, int page, int size) {
        String normalizedActorId = ActorIdentityValidator.validateAndNormalize(actorUserId);
        String normalizedGroupId = validateGroupId(groupId);
        validatePagination(page, size);

        groupAuthorizationClient.verifyReadPermission(normalizedGroupId, normalizedActorId);

        Page<Album> albumPage = albumRepository.findGroupAlbumsPage(normalizedGroupId, PageRequest.of(page, size));
        List<UUID> albumIds = albumPage.getContent().stream()
                .map(Album::getId)
                .toList();

        Map<UUID, Long> visibleCounts = loadVisibleItemCounts(albumIds);

        List<AlbumResponse> albums = albumPage.getContent().stream()
                .map(album -> new AlbumResponse(
                        album.getId(),
                        album.getGroupId(),
                        album.getName(),
                        album.getDescription(),
                        album.getCreatedBy(),
                        visibleCounts.getOrDefault(album.getId(), 0L),
                        album.getCreatedAt(),
                        album.getUpdatedAt()
                ))
                .toList();

        return new AlbumListResponse(
                normalizedGroupId,
                albumPage.getNumber(),
                albumPage.getSize(),
                albumPage.getTotalElements(),
                albumPage.getTotalPages(),
                albumPage.hasNext(),
                albums
        );
    }

    /**
     * Returns album metadata and paginated {@code READY + CLEAN} media entries for an authorized group reader.
     */
    @Transactional(readOnly = true)
    public AlbumDetailResponse getAlbumDetails(UUID albumId, String actorUserId, int page, int size) {
        String normalizedActorId = ActorIdentityValidator.validateAndNormalize(actorUserId);
        if (albumId == null) {
            throw new IllegalArgumentException("albumId must not be null");
        }
        validatePagination(page, size);

        Album album = albumRepository.findById(albumId)
                .orElseThrow(() -> new ResourceNotFoundException("Album was not found"));

        groupAuthorizationClient.verifyReadPermission(album.getGroupId(), normalizedActorId);

        Page<AlbumItem> itemPage = albumItemRepository.findVisibleItemsByAlbumId(
                album.getId(),
                MediaStatus.READY,
                ScanStatus.CLEAN,
                PageRequest.of(page, size)
        );

        List<UUID> assetIds = itemPage.getContent().stream()
                .map(item -> item.getMediaAsset().getId())
                .toList();

        Map<UUID, List<ThumbnailVariant>> variantsByAsset = loadReadyVariantsByAsset(assetIds);

        List<AlbumItemResponse> items = itemPage.getContent().stream()
                .map(item -> toAlbumItemResponse(item, variantsByAsset))
                .toList();

        return new AlbumDetailResponse(
                album.getId(),
                album.getGroupId(),
                album.getName(),
                album.getDescription(),
                album.getCreatedBy(),
                album.getCreatedAt(),
                album.getUpdatedAt(),
                itemPage.getNumber(),
                itemPage.getSize(),
                itemPage.getTotalElements(),
                itemPage.getTotalPages(),
                itemPage.hasNext(),
                items
        );
    }

    /**
     * Associates an eligible {@code READY + CLEAN} media asset in the same group with the target album.
     * Serializes concurrent mutations on the parent album row via {@code PESSIMISTIC_WRITE}.
     */
    @Transactional
    public AlbumItemResponse addMediaToAlbum(UUID albumId, String actorUserId, AddAlbumItemRequest request) {
        String normalizedActorId = ActorIdentityValidator.validateAndNormalize(actorUserId);
        if (albumId == null) {
            throw new IllegalArgumentException("albumId must not be null");
        }
        if (request == null || request.mediaAssetId() == null) {
            throw new IllegalArgumentException("mediaAssetId is required");
        }

        Album unlockedAlbum = albumRepository.findById(albumId)
                .orElseThrow(() -> new ResourceNotFoundException("Album was not found"));

        groupAuthorizationClient.verifyWritePermission(unlockedAlbum.getGroupId(), normalizedActorId);

        Album album = albumRepository.findByIdForUpdate(albumId)
                .orElseThrow(() -> new ResourceNotFoundException("Album was not found"));

        MediaAsset asset = mediaAssetRepository.findById(request.mediaAssetId())
                .orElseThrow(() -> new ResourceNotFoundException("Media asset was not found"));

        if (!album.getGroupId().equals(asset.getGroupId())) {
            throw new ResourceNotFoundException("Media asset was not found");
        }

        if (asset.getStatus() != MediaStatus.READY || asset.getScanStatus() != ScanStatus.CLEAN) {
            throw new InvalidUploadStateException("Media asset is not eligible to be added to an album");
        }

        if (albumItemRepository.existsByAlbumIdAndMediaAssetId(album.getId(), asset.getId())) {
            throw new DuplicateResourceException("Media asset is already in this album");
        }

        Instant now = clock.instant();
        AlbumItem item = new AlbumItem();
        item.setAlbum(album);
        item.setMediaAsset(asset);
        item.setAddedBy(normalizedActorId);
        item.setSortOrder(0);
        item.setCreatedAt(now);

        AlbumItem savedItem;
        try {
            savedItem = albumItemRepository.saveAndFlush(item);
        } catch (DataIntegrityViolationException ex) {
            if (isConstraintViolation(ex, ALBUM_ITEM_UNIQUE_CONSTRAINT)) {
                throw new DuplicateResourceException("Media asset is already in this album");
            }
            throw ex;
        }

        album.setUpdatedAt(now);
        albumRepository.save(album);

        recordAuditLog(album.getGroupId(), normalizedActorId, "ALBUM_ITEM_ADDED", "ALBUM", album.getId(), now);

        Map<UUID, List<ThumbnailVariant>> variantsByAsset = loadReadyVariantsByAsset(List.of(asset.getId()));
        return toAlbumItemResponse(savedItem, variantsByAsset);
    }

    /**
     * Removes only the album-media association without deleting the underlying {@link MediaAsset} or MinIO object.
     */
    @Transactional
    public void removeMediaFromAlbum(UUID albumId, UUID mediaId, String actorUserId) {
        String normalizedActorId = ActorIdentityValidator.validateAndNormalize(actorUserId);
        if (albumId == null) {
            throw new IllegalArgumentException("albumId must not be null");
        }
        if (mediaId == null) {
            throw new IllegalArgumentException("mediaId must not be null");
        }

        Album unlockedAlbum = albumRepository.findById(albumId)
                .orElseThrow(() -> new ResourceNotFoundException("Album was not found"));

        groupAuthorizationClient.verifyWritePermission(unlockedAlbum.getGroupId(), normalizedActorId);

        Album album = albumRepository.findByIdForUpdate(albumId)
                .orElseThrow(() -> new ResourceNotFoundException("Album was not found"));

        AlbumItem item = albumItemRepository.findByAlbumIdAndMediaAssetId(album.getId(), mediaId)
                .orElseThrow(() -> new ResourceNotFoundException("Album item association was not found"));

        Instant now = clock.instant();
        if (album.getCoverMedia() != null && mediaId.equals(album.getCoverMedia().getId())) {
            album.setCoverMedia(null);
        }
        album.setUpdatedAt(now);
        albumRepository.save(album);

        albumItemRepository.delete(item);

        recordAuditLog(album.getGroupId(), normalizedActorId, "ALBUM_ITEM_REMOVED", "ALBUM", album.getId(), now);
    }

    /**
     * Deletes an album and its item associations while preserving all underlying media assets and MinIO objects.
     */
    @Transactional
    public void deleteAlbum(UUID albumId, String actorUserId) {
        String normalizedActorId = ActorIdentityValidator.validateAndNormalize(actorUserId);
        if (albumId == null) {
            throw new IllegalArgumentException("albumId must not be null");
        }

        Album unlockedAlbum = albumRepository.findById(albumId)
                .orElseThrow(() -> new ResourceNotFoundException("Album was not found"));

        groupAuthorizationClient.verifyWritePermission(unlockedAlbum.getGroupId(), normalizedActorId);

        Album album = albumRepository.findByIdForUpdate(albumId)
                .orElseThrow(() -> new ResourceNotFoundException("Album was not found"));

        String groupId = album.getGroupId();
        UUID targetAlbumId = album.getId();

        albumItemRepository.deleteByAlbumId(targetAlbumId);
        albumRepository.delete(album);

        recordAuditLog(groupId, normalizedActorId, "ALBUM_DELETED", "ALBUM", targetAlbumId, clock.instant());
    }

    private AlbumItemResponse toAlbumItemResponse(
            AlbumItem item,
            Map<UUID, List<ThumbnailVariant>> variantsByAsset
    ) {
        MediaAsset asset = item.getMediaAsset();
        return new AlbumItemResponse(
                asset.getId(),
                asset.getUploadedBy(),
                asset.getOriginalFilename(),
                asset.getContentType(),
                asset.getSizeBytes(),
                asset.getWidth(),
                asset.getHeight(),
                asset.getCaption(),
                item.getSortOrder(),
                item.getAddedBy(),
                item.getCreatedAt(),
                asset.getCreatedAt(),
                variantsByAsset.getOrDefault(asset.getId(), List.of())
        );
    }

    private Map<UUID, Long> loadVisibleItemCounts(List<UUID> albumIds) {
        if (albumIds.isEmpty()) {
            return Map.of();
        }
        List<Object[]> rows = albumItemRepository.countVisibleItemsByAlbumIds(
                albumIds,
                MediaStatus.READY,
                ScanStatus.CLEAN
        );
        Map<UUID, Long> counts = new LinkedHashMap<>();
        for (Object[] row : rows) {
            if (row != null && row.length >= 2 && row[0] instanceof UUID id && row[1] instanceof Number count) {
                counts.put(id, count.longValue());
            }
        }
        return counts;
    }

    private Map<UUID, List<ThumbnailVariant>> loadReadyVariantsByAsset(List<UUID> assetIds) {
        if (assetIds.isEmpty()) {
            return Map.of();
        }
        List<MediaThumbnail> thumbnails = mediaThumbnailRepository
                .findByMediaAssetIdInAndStatus(assetIds, ThumbnailStatus.READY);

        Map<UUID, List<ThumbnailVariant>> grouped = new LinkedHashMap<>();
        for (MediaThumbnail thumbnail : thumbnails) {
            grouped.computeIfAbsent(thumbnail.getMediaAsset().getId(), ignored -> new ArrayList<>())
                    .add(thumbnail.getVariant());
        }
        grouped.replaceAll((id, list) -> list.stream()
                .distinct()
                .sorted(Comparator.comparingInt(ThumbnailVariant::ordinal))
                .toList());
        return grouped;
    }

    private void recordAuditLog(
            String groupId,
            String actorUserId,
            String action,
            String targetType,
            UUID targetId,
            Instant createdAt
    ) {
        MediaAuditLog auditLog = new MediaAuditLog();
        auditLog.setGroupId(groupId);
        auditLog.setActorUserId(actorUserId);
        auditLog.setAction(action);
        auditLog.setTargetType(targetType);
        auditLog.setTargetId(targetId);
        auditLog.setCreatedAt(createdAt);
        mediaAuditLogRepository.save(auditLog);
    }

    private boolean isConstraintViolation(DataIntegrityViolationException ex, String constraintName) {
        Throwable current = ex;
        while (current != null) {
            if (current instanceof ConstraintViolationException cve) {
                String actualName = cve.getConstraintName();
                if (actualName != null
                        && actualName.toLowerCase(Locale.ROOT).contains(constraintName.toLowerCase(Locale.ROOT))) {
                    return true;
                }
            }
            if (current.getMessage() != null
                    && current.getMessage().toLowerCase(Locale.ROOT).contains(constraintName.toLowerCase(Locale.ROOT))) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private String validateGroupId(String groupId) {
        if (groupId == null || groupId.isBlank()) {
            throw new IllegalArgumentException("groupId must not be blank");
        }
        String trimmed = groupId.trim();
        if (trimmed.length() > MAX_GROUP_ID_LENGTH || !SAFE_GROUP_ID_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("groupId contains invalid characters or exceeds maximum length");
        }
        return trimmed;
    }

    private String validateAlbumName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name is required");
        }
        String trimmed = name.trim();
        if (trimmed.length() > MAX_ALBUM_NAME_LENGTH) {
            throw new IllegalArgumentException("name must not exceed " + MAX_ALBUM_NAME_LENGTH + " characters");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch < 0x20 || ch == 0x7F) {
                throw new IllegalArgumentException("name contains unsupported control characters");
            }
        }
        return trimmed;
    }

    private String sanitizeOptionalDescription(String description) {
        if (description == null) {
            return null;
        }
        String trimmed = description.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_ALBUM_DESCRIPTION_LENGTH) {
            throw new IllegalArgumentException(
                    "description must not exceed " + MAX_ALBUM_DESCRIPTION_LENGTH + " characters"
            );
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch == '\0') {
                throw new IllegalArgumentException("description contains invalid null characters");
            }
        }
        return trimmed;
    }

    private void validatePagination(int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("page must be zero or positive");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
    }
}
