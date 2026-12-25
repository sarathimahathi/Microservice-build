package com.circleup.media_service.service;

import com.circleup.media_service.config.CorrelationIdSupport;
import com.circleup.media_service.dto.MediaDetailResponse;
import com.circleup.media_service.dto.UpdateMediaMetadataRequest;
import com.circleup.media_service.entity.Album;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.MediaThumbnail;
import com.circleup.media_service.entity.OutboxEvent;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.ThumbnailStatus;
import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.InvalidUploadStateException;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.repository.AlbumItemRepository;
import com.circleup.media_service.repository.AlbumRepository;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.security.ActorIdentityValidator;
import com.circleup.media_service.security.GroupAuthorizationClient;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Executes transactional PostgreSQL mutations for media caption updates and idempotent soft deletion
 * with consistent lock ordering ({@code MediaAsset -> Album (sorted UUID) -> StorageUsage})
 * so external MinIO object deletions run strictly post-commit in {@link MediaManagementService}.
 */
@Service
public class MediaManagementStateService {

    public static final String EVENT_MEDIA_DELETED = "MEDIA_DELETED";
    private static final int MAX_CAPTION_LENGTH = 500;

    private final MediaAssetRepository mediaAssetRepository;
    private final MediaThumbnailRepository mediaThumbnailRepository;
    private final AlbumRepository albumRepository;
    private final AlbumItemRepository albumItemRepository;
    private final StorageQuotaService storageQuotaService;
    private final MediaAuditLogRepository mediaAuditLogRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final GroupAuthorizationClient groupAuthorizationClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public MediaManagementStateService(
            MediaAssetRepository mediaAssetRepository,
            MediaThumbnailRepository mediaThumbnailRepository,
            AlbumRepository albumRepository,
            AlbumItemRepository albumItemRepository,
            StorageQuotaService storageQuotaService,
            MediaAuditLogRepository mediaAuditLogRepository,
            OutboxEventRepository outboxEventRepository,
            GroupAuthorizationClient groupAuthorizationClient,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.mediaAssetRepository = mediaAssetRepository;
        this.mediaThumbnailRepository = mediaThumbnailRepository;
        this.albumRepository = albumRepository;
        this.albumItemRepository = albumItemRepository;
        this.storageQuotaService = storageQuotaService;
        this.mediaAuditLogRepository = mediaAuditLogRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.groupAuthorizationClient = groupAuthorizationClient;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * Updates mutable caption metadata for an eligible {@code READY + CLEAN} asset after verifying
     * group write permission and uploader ownership.
     */
    @Transactional
    public MediaDetailResponse updateMetadata(
            UUID mediaId,
            String actorUserId,
            UpdateMediaMetadataRequest request
    ) {
        String normalizedActorId = ActorIdentityValidator.validateAndNormalize(actorUserId);
        if (mediaId == null) {
            throw new IllegalArgumentException("mediaId must not be null");
        }
        if (request == null) {
            throw new IllegalArgumentException("Metadata update request body is required");
        }

        String normalizedCaption = normalizeCaption(request.caption());

        MediaAsset asset = mediaAssetRepository.findByIdForUpdate(mediaId)
                .orElseThrow(() -> new ResourceNotFoundException("Media asset was not found"));

        groupAuthorizationClient.verifyWritePermission(asset.getGroupId(), normalizedActorId);

        if (asset.getStatus() == MediaStatus.DELETED
                || asset.getStatus() == MediaStatus.MODERATED_REMOVED) {
            throw new ResourceNotFoundException("Media asset was not found");
        }
        if (!normalizedActorId.equals(asset.getUploadedBy())) {
            throw new GroupAccessDeniedException("Only the uploader may update this media asset");
        }
        if (asset.getStatus() != MediaStatus.READY || asset.getScanStatus() != ScanStatus.CLEAN) {
            throw new InvalidUploadStateException(
                    "Media asset metadata cannot be updated in state " + asset.getStatus()
            );
        }

        Instant now = clock.instant();
        asset.setCaption(normalizedCaption);
        asset.setUpdatedAt(now);
        MediaAsset saved = mediaAssetRepository.saveAndFlush(asset);

        recordAuditLog(saved, normalizedActorId, "MEDIA_METADATA_UPDATED", null, now);

        List<ThumbnailVariant> variants = mediaThumbnailRepository
                .findByMediaAssetIdAndStatus(saved.getId(), ThumbnailStatus.READY)
                .stream()
                .map(MediaThumbnail::getVariant)
                .distinct()
                .sorted(Comparator.comparingInt(ThumbnailVariant::ordinal))
                .toList();

        return new MediaDetailResponse(
                saved.getId(),
                saved.getGroupId(),
                saved.getUploadedBy(),
                saved.getOriginalFilename(),
                saved.getContentType(),
                saved.getSizeBytes(),
                saved.getWidth(),
                saved.getHeight(),
                saved.getCaption(),
                saved.getChecksumSha256(),
                saved.getStatus(),
                saved.getScanStatus(),
                saved.getCreatedAt(),
                saved.getUpdatedAt(),
                variants
        );
    }

    /**
     * Performs idempotent database soft deletion ({@link MediaStatus#DELETED} + {@code deletedAt}),
     * clears album items and cover references, releases committed quota once, and returns the
     * MinIO object keys to delete strictly after the transaction commits.
     */
    @Transactional
    public SoftDeletionResult softDeleteMedia(UUID mediaId, String actorUserId) {
        String normalizedActorId = ActorIdentityValidator.validateAndNormalize(actorUserId);
        if (mediaId == null) {
            throw new IllegalArgumentException("mediaId must not be null");
        }

        MediaAsset asset = mediaAssetRepository.findByIdForUpdate(mediaId)
                .orElseThrow(() -> new ResourceNotFoundException("Media asset was not found"));

        groupAuthorizationClient.verifyWritePermission(asset.getGroupId(), normalizedActorId);

        if (!normalizedActorId.equals(asset.getUploadedBy())) {
            throw new GroupAccessDeniedException("Only the uploader may delete this media asset");
        }

        if (asset.getStatus() == MediaStatus.DELETED) {
            return SoftDeletionResult.alreadyDeleted(asset.getId());
        }
        if (asset.getStatus() == MediaStatus.MODERATED_REMOVED) {
            throw new InvalidUploadStateException("Media asset has already been removed by moderation");
        }

        if (asset.getStatus() != MediaStatus.READY || asset.getScanStatus() != ScanStatus.CLEAN) {
            throw new InvalidUploadStateException(
                    "Media asset cannot be deleted in state " + asset.getStatus()
            );
        }

        Instant now = clock.instant();

        Set<UUID> impactedAlbumIds = new TreeSet<>();
        impactedAlbumIds.addAll(albumRepository.findAlbumIdsByCoverMediaIdOrderByIdAsc(asset.getId()));
        impactedAlbumIds.addAll(albumItemRepository.findDistinctAlbumIdsByMediaAssetIdOrderByAlbumIdAsc(asset.getId()));

        for (UUID albumId : impactedAlbumIds) {
            albumRepository.findByIdForUpdate(albumId).ifPresent(album -> {
                if (album.getCoverMedia() != null && asset.getId().equals(album.getCoverMedia().getId())) {
                    album.setCoverMedia(null);
                }
                album.setUpdatedAt(now);
                albumRepository.save(album);
            });
        }
        if (!impactedAlbumIds.isEmpty()) {
            albumItemRepository.deleteByMediaAssetId(asset.getId());
        }

        if (asset.getSizeBytes() != null && asset.getSizeBytes() > 0L) {
            storageQuotaService.releaseCommittedUsage(asset.getGroupId(), asset.getSizeBytes(), now);
        }

        List<String> thumbnailKeys = mediaThumbnailRepository.findByMediaAssetId(asset.getId())
                .stream()
                .map(MediaThumbnail::getObjectKey)
                .filter(key -> key != null && !key.isBlank())
                .distinct()
                .toList();

        asset.setStatus(MediaStatus.DELETED);
        asset.setDeletedAt(now);
        asset.setUpdatedAt(now);
        mediaAssetRepository.saveAndFlush(asset);

        recordAuditLog(asset, normalizedActorId, EVENT_MEDIA_DELETED, null, now);
        recordDeletionOutboxEvent(asset, "Deleted by uploader", now);

        return SoftDeletionResult.deleted(asset.getId(), asset.getObjectKey(), thumbnailKeys);
    }

    /**
     * Records an operational audit marker when post-commit MinIO cleanup of a deleted asset
     * (original or thumbnail objects) fails, without leaking object keys or altering DB state.
     */
    @Transactional
    public void recordDeletedObjectCleanupFailure(UUID mediaAssetId, int failedObjectCount, String errorType) {
        if (mediaAssetId == null) {
            return;
        }
        mediaAssetRepository.findById(mediaAssetId).ifPresent(asset -> {
            String safeError = (errorType == null || errorType.isBlank()) ? "StorageException" : errorType.trim();
            recordAuditLog(
                    asset,
                    asset.getUploadedBy(),
                    "DELETED_OBJECT_CLEANUP_FAILED",
                    "Post-commit MinIO cleanup failed for " + failedObjectCount
                            + " object(s) (" + safeError + ")",
                    clock.instant()
            );
        });
    }

    private void recordAuditLog(
            MediaAsset asset,
            String actorUserId,
            String action,
            String reason,
            Instant createdAt
    ) {
        MediaAuditLog auditLog = new MediaAuditLog();
        auditLog.setGroupId(asset.getGroupId());
        auditLog.setActorUserId(actorUserId);
        auditLog.setAction(action);
        auditLog.setTargetType(UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET);
        auditLog.setTargetId(asset.getId());
        auditLog.setReason(reason);
        auditLog.setCreatedAt(createdAt);
        mediaAuditLogRepository.save(auditLog);
    }

    private void recordDeletionOutboxEvent(MediaAsset asset, String reason, Instant now) {
        if (outboxEventRepository.existsByAggregateTypeAndAggregateIdAndEventType(
                UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, asset.getId(), EVENT_MEDIA_DELETED)) {
            return;
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", EVENT_MEDIA_DELETED);
        payload.put("mediaAssetId", asset.getId().toString());
        payload.put("groupId", asset.getGroupId());
        payload.put("uploadedBy", asset.getUploadedBy());
        payload.put("status", asset.getStatus().name());
        payload.put("scanStatus", asset.getScanStatus().name());
        payload.put("contentType", asset.getContentType());
        payload.put("sizeBytes", asset.getSizeBytes());
        if (reason != null) {
            payload.put("reason", reason);
        }
        payload.put("occurredAt", now.toString());

        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setEventType(EVENT_MEDIA_DELETED);
        outboxEvent.setAggregateType(UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET);
        outboxEvent.setAggregateId(asset.getId());
        outboxEvent.setSchemaVersion(1);
        outboxEvent.setPayload(objectMapper.writeValueAsString(payload));
        outboxEvent.setCorrelationId(CorrelationIdSupport.currentOrGenerate());
        outboxEvent.setRetryCount(0);
        outboxEvent.setNextAttemptAt(now);
        outboxEvent.setCreatedAt(now);
        outboxEventRepository.save(outboxEvent);
    }

    private String normalizeCaption(String caption) {
        if (caption == null) {
            return null;
        }
        String trimmed = caption.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_CAPTION_LENGTH) {
            throw new IllegalArgumentException("caption must not exceed " + MAX_CAPTION_LENGTH + " characters");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch == '\0' || ((ch < 0x20 || ch == 0x7F) && ch != '\n' && ch != '\r' && ch != '\t')) {
                throw new IllegalArgumentException("caption contains unsupported control characters");
            }
        }
        return trimmed;
    }

    public record SoftDeletionResult(
            boolean deletedNow,
            UUID mediaAssetId,
            String originalObjectKey,
            List<String> thumbnailObjectKeys
    ) {
        public static SoftDeletionResult deleted(
                UUID mediaAssetId,
                String originalObjectKey,
                List<String> thumbnailObjectKeys
        ) {
            return new SoftDeletionResult(true, mediaAssetId, originalObjectKey, List.copyOf(thumbnailObjectKeys));
        }

        public static SoftDeletionResult alreadyDeleted(UUID mediaAssetId) {
            return new SoftDeletionResult(false, mediaAssetId, null, List.of());
        }
    }
}
