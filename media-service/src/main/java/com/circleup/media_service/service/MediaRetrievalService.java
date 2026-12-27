package com.circleup.media_service.service;

import com.circleup.media_service.dto.MediaDetailResponse;
import com.circleup.media_service.dto.MediaDownloadResponse;
import com.circleup.media_service.dto.MediaGalleryItemResponse;
import com.circleup.media_service.dto.MediaGalleryResponse;
import com.circleup.media_service.dto.MediaThumbnailItemResponse;
import com.circleup.media_service.dto.MediaThumbnailsResponse;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.MediaThumbnail;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.ThumbnailStatus;
import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.exception.UploadedObjectNotFoundException;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.security.ActorIdentityValidator;
import com.circleup.media_service.security.GroupAuthorizationClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Provides authorized gallery browsing, metadata retrieval, and short-lived presigned URLs
 * exclusively for {@code READY} and {@code CLEAN} media assets.
 */
@Service
public class MediaRetrievalService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 50;

    private static final Logger log = LoggerFactory.getLogger(MediaRetrievalService.class);
    private static final int MAX_GROUP_ID_LENGTH = 100;
    private static final Pattern SAFE_GROUP_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]+$");

    private final MediaAssetRepository mediaAssetRepository;
    private final MediaThumbnailRepository mediaThumbnailRepository;
    private final MinioStorageService minioStorageService;
    private final GroupAuthorizationClient groupAuthorizationClient;
    private final Clock clock;

    public MediaRetrievalService(
            MediaAssetRepository mediaAssetRepository,
            MediaThumbnailRepository mediaThumbnailRepository,
            MinioStorageService minioStorageService,
            GroupAuthorizationClient groupAuthorizationClient,
            Clock clock
    ) {
        this.mediaAssetRepository = mediaAssetRepository;
        this.mediaThumbnailRepository = mediaThumbnailRepository;
        this.minioStorageService = minioStorageService;
        this.groupAuthorizationClient = groupAuthorizationClient;
        this.clock = clock;
    }

    /**
     * Returns paginated newest-first {@code READY + CLEAN} media for an authorized group member.
     * Batch-loads ready thumbnails in a single query to avoid N+1 database queries.
     */
    @Transactional(readOnly = true)
    public MediaGalleryResponse getGroupGallery(String groupId, String actorUserId, int page, int size) {
        String normalizedActorId = ActorIdentityValidator.validateAndNormalize(actorUserId);
        String normalizedGroupId = validateGroupId(groupId);
        validatePagination(page, size);

        groupAuthorizationClient.verifyReadPermission(normalizedGroupId, normalizedActorId);

        Page<MediaAsset> galleryPage = mediaAssetRepository.findGalleryPage(
                normalizedGroupId,
                MediaStatus.READY,
                ScanStatus.CLEAN,
                PageRequest.of(page, size)
        );

        List<UUID> assetIds = galleryPage.getContent().stream()
                .map(MediaAsset::getId)
                .toList();

        Map<UUID, List<ThumbnailVariant>> variantsByAsset = loadReadyVariantsByAsset(assetIds);

        List<MediaGalleryItemResponse> items = galleryPage.getContent().stream()
                .map(asset -> new MediaGalleryItemResponse(
                        asset.getId(),
                        asset.getGroupId(),
                        asset.getUploadedBy(),
                        asset.getOriginalFilename(),
                        asset.getContentType(),
                        asset.getSizeBytes(),
                        asset.getWidth(),
                        asset.getHeight(),
                        asset.getCaption(),
                        asset.getCreatedAt(),
                        variantsByAsset.getOrDefault(asset.getId(), List.of())
                ))
                .toList();

        return new MediaGalleryResponse(
                normalizedGroupId,
                galleryPage.getNumber(),
                galleryPage.getSize(),
                galleryPage.getTotalElements(),
                galleryPage.getTotalPages(),
                galleryPage.hasNext(),
                items
        );
    }

    /**
     * Returns safe metadata for an individual {@code READY + CLEAN} media asset after group authorization.
     */
    @Transactional(readOnly = true)
    public MediaDetailResponse getMediaDetails(UUID mediaId, String actorUserId) {
        MediaAsset asset = requireVisibleAndAuthorizedAsset(mediaId, actorUserId);
        List<ThumbnailVariant> variants = mediaThumbnailRepository
                .findByMediaAssetIdAndStatus(asset.getId(), ThumbnailStatus.READY)
                .stream()
                .map(MediaThumbnail::getVariant)
                .sorted(Comparator.comparingInt(ThumbnailVariant::ordinal))
                .toList();

        return new MediaDetailResponse(
                asset.getId(),
                asset.getGroupId(),
                asset.getUploadedBy(),
                asset.getOriginalFilename(),
                asset.getContentType(),
                asset.getSizeBytes(),
                asset.getWidth(),
                asset.getHeight(),
                asset.getCaption(),
                asset.getChecksumSha256(),
                asset.getStatus(),
                asset.getScanStatus(),
                asset.getCreatedAt(),
                asset.getUpdatedAt(),
                variants
        );
    }

    /**
     * Generates short-lived presigned GET URLs for available {@code READY} thumbnails of a {@code READY + CLEAN} asset.
     */
    public MediaThumbnailsResponse getThumbnailUrls(UUID mediaId, String actorUserId) {
        MediaAsset asset = requireVisibleAndAuthorizedAsset(mediaId, actorUserId);

        List<MediaThumbnail> readyThumbnails = mediaThumbnailRepository
                .findByMediaAssetIdAndStatus(asset.getId(), ThumbnailStatus.READY)
                .stream()
                .sorted(Comparator.comparingInt(t -> t.getVariant().ordinal()))
                .toList();

        int expirySeconds = minioStorageService.getPresignedUrlExpirySeconds();
        Duration expiry = Duration.ofSeconds(expirySeconds);
        Instant expiresAt = clock.instant().plus(expiry);

        List<MediaThumbnailItemResponse> items = new ArrayList<>(readyThumbnails.size());
        for (MediaThumbnail thumbnail : readyThumbnails) {
            if (!minioStorageService.objectExists(thumbnail.getObjectKey())) {
                log.warn("Thumbnail object missing in storage for media {} variant {}; skipping",
                        asset.getId(), thumbnail.getVariant());
                continue;
            }
            String presignedUrl = minioStorageService.generatePresignedGetUrl(thumbnail.getObjectKey(), expiry);
            items.add(new MediaThumbnailItemResponse(
                    thumbnail.getVariant(),
                    thumbnail.getContentType(),
                    thumbnail.getWidth(),
                    thumbnail.getHeight(),
                    thumbnail.getSizeBytes(),
                    presignedUrl,
                    expiresAt
            ));
        }

        return new MediaThumbnailsResponse(
                asset.getId(),
                asset.getGroupId(),
                expirySeconds,
                expiresAt,
                List.copyOf(items)
        );
    }

    /**
     * Generates a short-lived presigned GET URL for downloading the original {@code READY + CLEAN} media file.
     */
    public MediaDownloadResponse getOriginalDownloadUrl(UUID mediaId, String actorUserId) {
        MediaAsset asset = requireVisibleAndAuthorizedAsset(mediaId, actorUserId);

        if (!minioStorageService.objectExists(asset.getObjectKey())) {
            throw new UploadedObjectNotFoundException("Media object was not found in storage");
        }

        int expirySeconds = minioStorageService.getPresignedUrlExpirySeconds();
        Duration expiry = Duration.ofSeconds(expirySeconds);
        Instant expiresAt = clock.instant().plus(expiry);
        String downloadUrl = minioStorageService.generatePresignedGetUrl(asset.getObjectKey(), expiry);

        return new MediaDownloadResponse(
                asset.getId(),
                asset.getGroupId(),
                asset.getOriginalFilename(),
                asset.getContentType(),
                asset.getSizeBytes(),
                downloadUrl,
                expirySeconds,
                expiresAt
        );
    }

    private MediaAsset requireVisibleAndAuthorizedAsset(UUID mediaId, String actorUserId) {
        String normalizedActorId = ActorIdentityValidator.validateAndNormalize(actorUserId);
        if (mediaId == null) {
            throw new IllegalArgumentException("mediaId must not be null");
        }

        MediaAsset asset = mediaAssetRepository.findVisibleById(mediaId, MediaStatus.READY, ScanStatus.CLEAN)
                .orElseThrow(() -> new ResourceNotFoundException("Media asset was not found"));

        groupAuthorizationClient.verifyReadPermission(asset.getGroupId(), normalizedActorId);
        return asset;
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

    private void validatePagination(int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("page must be zero or positive");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
    }
}
