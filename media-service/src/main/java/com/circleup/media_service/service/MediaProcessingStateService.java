package com.circleup.media_service.service;

import com.circleup.media_service.config.CorrelationIdSupport;
import com.circleup.media_service.config.ProcessingProperties;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.MediaThumbnail;
import com.circleup.media_service.entity.OutboxEvent;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.ThumbnailStatus;
import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Manages short database transactions for claiming post-upload processing work and recording
 * {@code PROCESSING -> READY / REJECTED / FAILED_RETRYABLE} state transitions without holding
 * database locks across external MinIO, ImageIO, or ClamAV operations.
 */
@Service
public class MediaProcessingStateService {

    public static final String EVENT_MEDIA_READY = "MEDIA_READY";
    public static final String EVENT_MEDIA_REJECTED = "MEDIA_REJECTED";

    private final OutboxEventRepository outboxEventRepository;
    private final MediaAssetRepository mediaAssetRepository;
    private final MediaThumbnailRepository mediaThumbnailRepository;
    private final MediaAuditLogRepository mediaAuditLogRepository;
    private final StorageQuotaService storageQuotaService;
    private final ProcessingProperties processingProperties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public MediaProcessingStateService(
            OutboxEventRepository outboxEventRepository,
            MediaAssetRepository mediaAssetRepository,
            MediaThumbnailRepository mediaThumbnailRepository,
            MediaAuditLogRepository mediaAuditLogRepository,
            StorageQuotaService storageQuotaService,
            ProcessingProperties processingProperties,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.mediaAssetRepository = mediaAssetRepository;
        this.mediaThumbnailRepository = mediaThumbnailRepository;
        this.mediaAuditLogRepository = mediaAuditLogRepository;
        this.storageQuotaService = storageQuotaService;
        this.processingProperties = processingProperties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * Claims up to {@code batchSize} pending {@code MEDIA_UPLOAD_COMPLETED} outbox events using
     * {@code FOR UPDATE SKIP LOCKED}, transitions eligible assets to {@code PROCESSING}, and commits.
     */
    @Transactional
    public List<ClaimedProcessingTask> claimPendingBatch() {
        Instant now = clock.instant();
        List<OutboxEvent> events = outboxEventRepository.findClaimableEventsForUpdate(
                UploadCompletionService.EVENT_MEDIA_UPLOAD_COMPLETED,
                now,
                processingProperties.getBatchSize()
        );

        List<ClaimedProcessingTask> claimed = new ArrayList<>();
        for (OutboxEvent event : events) {
            Optional<MediaAsset> maybeAsset = mediaAssetRepository.findByIdForUpdate(event.getAggregateId());
            if (maybeAsset.isEmpty()) {
                markTriggerEventFinished(event, now, "Media asset not found");
                continue;
            }

            MediaAsset asset = maybeAsset.get();
            MediaStatus status = asset.getStatus();
            if (status == MediaStatus.READY
                    || status == MediaStatus.REJECTED
                    || status == MediaStatus.DELETED
                    || status == MediaStatus.EXPIRED) {
                markTriggerEventFinished(event, now, null);
                continue;
            }

            if (status != MediaStatus.UPLOADED
                    && status != MediaStatus.FAILED_RETRYABLE
                    && status != MediaStatus.PROCESSING) {
                continue;
            }

            UUID claimToken = UUID.randomUUID();
            event.setClaimToken(claimToken);
            event.setLockedUntil(now.plusSeconds(processingProperties.getClaimLeaseSeconds()));
            outboxEventRepository.save(event);

            asset.setStatus(MediaStatus.PROCESSING);
            asset.setScanStatus(ScanStatus.SCANNING);
            asset.setScanAttempts(asset.getScanAttempts() + 1);
            asset.setProcessingError(null);
            asset.setUpdatedAt(now);
            mediaAssetRepository.save(asset);

            claimed.add(new ClaimedProcessingTask(
                    event.getId(),
                    claimToken,
                    asset.getId(),
                    asset.getGroupId(),
                    asset.getObjectKey(),
                    asset.getBucketName(),
                    asset.getOriginalFilename(),
                    asset.getContentType(),
                    asset.getSizeBytes(),
                    asset.getChecksumSha256(),
                    event.getCorrelationId()
            ));
        }

        return claimed;
    }

    /**
     * Persists generated thumbnail metadata, marks the asset {@code READY} and {@code CLEAN},
     * marks the trigger outbox event published, and emits a {@code MEDIA_READY} outbox event.
     */
    @Transactional
    public CompletionCommitOutcome markReady(
            ClaimedProcessingTask task,
            ValidatedImageMetadata imageMetadata,
            String sha256Hex,
            List<UploadedThumbnailRecord> uploadedThumbnails
    ) {
        Instant now = clock.instant();
        OutboxEvent triggerEvent = outboxEventRepository.findById(task.outboxEventId()).orElse(null);
        MediaAsset asset = mediaAssetRepository.findByIdForUpdate(task.mediaAssetId()).orElse(null);
        if (triggerEvent == null || asset == null) {
            return CompletionCommitOutcome.STALE_OR_ALREADY_HANDLED;
        }
        if (triggerEvent.getPublishedAt() != null
                || !task.claimToken().equals(triggerEvent.getClaimToken())
                || asset.getStatus() == MediaStatus.READY) {
            return CompletionCommitOutcome.STALE_OR_ALREADY_HANDLED;
        }

        for (UploadedThumbnailRecord thumb : uploadedThumbnails) {
            MediaThumbnail entity = mediaThumbnailRepository
                    .findByMediaAssetIdAndVariant(asset.getId(), thumb.variant())
                    .orElseGet(MediaThumbnail::new);
            entity.setMediaAsset(asset);
            entity.setVariant(thumb.variant());
            entity.setObjectKey(thumb.objectKey());
            entity.setBucketName(thumb.bucketName());
            entity.setContentType(thumb.contentType());
            entity.setWidth(thumb.width());
            entity.setHeight(thumb.height());
            entity.setSizeBytes(thumb.sizeBytes());
            entity.setStatus(ThumbnailStatus.READY);
            entity.setLastError(null);
            if (entity.getCreatedAt() == null) {
                entity.setCreatedAt(now);
            }
            entity.setUpdatedAt(now);
            mediaThumbnailRepository.save(entity);
        }

        asset.setStatus(MediaStatus.READY);
        asset.setScanStatus(ScanStatus.CLEAN);
        asset.setScanResult("CLEAN");
        asset.setScanError(null);
        asset.setScannedAt(now);
        asset.setWidth(imageMetadata.width());
        asset.setHeight(imageMetadata.height());
        if (sha256Hex != null) {
            asset.setChecksumSha256(sha256Hex);
        }
        asset.setProcessingError(null);
        asset.setUpdatedAt(now);
        mediaAssetRepository.save(asset);

        markTriggerEventFinished(triggerEvent, now, null);

        recordAudit(asset, "MEDIA_PROCESSED_READY", null, now);
        recordLifecycleOutboxEvent(asset, EVENT_MEDIA_READY, null, triggerEvent.getCorrelationId(), now);

        return CompletionCommitOutcome.COMMITTED;
    }

    /**
     * Marks an asset permanently {@code REJECTED} due to validation failure or detected malware
     * and releases its committed storage quota when transitioning from a post-completion state.
     */
    @Transactional
    public CompletionCommitOutcome markRejected(
            ClaimedProcessingTask task,
            boolean malwareDetected,
            String signature,
            String safeReason
    ) {
        Instant now = clock.instant();
        OutboxEvent triggerEvent = outboxEventRepository.findById(task.outboxEventId()).orElse(null);
        MediaAsset asset = mediaAssetRepository.findByIdForUpdate(task.mediaAssetId()).orElse(null);
        if (triggerEvent == null || asset == null) {
            return CompletionCommitOutcome.STALE_OR_ALREADY_HANDLED;
        }
        if (triggerEvent.getPublishedAt() != null
                || !task.claimToken().equals(triggerEvent.getClaimToken())
                || isTerminalStatus(asset.getStatus())) {
            return CompletionCommitOutcome.STALE_OR_ALREADY_HANDLED;
        }

        if (isCommittedQuotaState(asset.getStatus()) && asset.getSizeBytes() != null && asset.getSizeBytes() > 0L) {
            storageQuotaService.releaseCommittedUsage(asset.getGroupId(), asset.getSizeBytes(), now);
        }

        asset.setStatus(MediaStatus.REJECTED);
        if (malwareDetected) {
            asset.setScanStatus(ScanStatus.INFECTED);
            asset.setScanResult(signature);
            asset.setScanError("Malware detected during security scan");
            asset.setScannedAt(now);
        } else {
            asset.setScanStatus(ScanStatus.PENDING);
            asset.setScanError(null);
        }
        asset.setProcessingError(safeReason);
        asset.setUpdatedAt(now);
        mediaAssetRepository.save(asset);

        markTriggerEventFinished(triggerEvent, now, safeReason);

        recordAudit(
                asset,
                malwareDetected ? "MEDIA_REJECTED_MALWARE" : "MEDIA_REJECTED_INVALID",
                safeReason,
                now
        );
        recordLifecycleOutboxEvent(asset, EVENT_MEDIA_REJECTED, safeReason, triggerEvent.getCorrelationId(), now);
        return CompletionCommitOutcome.COMMITTED;
    }

    /**
     * Schedules a retry via {@code FAILED_RETRYABLE} while retry budget remains (preserving committed quota),
     * or permanently transitions the asset to {@code REJECTED} once retries are exhausted and releases
     * committed storage quota when transitioning from a post-completion state.
     */
    @Transactional
    public RetryDecision markRetryableOrRejected(
            ClaimedProcessingTask task,
            boolean scanFailed,
            String safeReason
    ) {
        Instant now = clock.instant();
        OutboxEvent triggerEvent = outboxEventRepository.findById(task.outboxEventId()).orElse(null);
        MediaAsset asset = mediaAssetRepository.findByIdForUpdate(task.mediaAssetId()).orElse(null);
        if (triggerEvent == null || asset == null) {
            return RetryDecision.IGNORED_STALE_CLAIM;
        }
        if (triggerEvent.getPublishedAt() != null
                || !task.claimToken().equals(triggerEvent.getClaimToken())
                || isTerminalStatus(asset.getStatus())) {
            return RetryDecision.IGNORED_STALE_CLAIM;
        }

        MediaStatus previousStatus = asset.getStatus();
        int nextRetryCount = asset.getRetryCount() + 1;
        asset.setRetryCount(nextRetryCount);
        triggerEvent.setRetryCount(triggerEvent.getRetryCount() + 1);
        asset.setProcessingError(safeReason);
        asset.setUpdatedAt(now);

        if (scanFailed) {
            asset.setScanStatus(ScanStatus.FAILED);
            asset.setScanError(safeReason);
            asset.setScannedAt(now);
        } else {
            asset.setScanStatus(ScanStatus.PENDING);
        }

        if (nextRetryCount <= processingProperties.getMaxRetries()) {
            asset.setStatus(MediaStatus.FAILED_RETRYABLE);
            mediaAssetRepository.save(asset);

            triggerEvent.setClaimToken(null);
            triggerEvent.setLockedUntil(null);
            triggerEvent.setNextAttemptAt(now.plusSeconds(processingProperties.getRetryDelaySeconds()));
            triggerEvent.setLastError(safeReason);
            outboxEventRepository.save(triggerEvent);

            recordAudit(asset, "MEDIA_PROCESSING_RETRY_SCHEDULED", safeReason, now);
            return RetryDecision.RETRY_SCHEDULED;
        }

        if (isCommittedQuotaState(previousStatus) && asset.getSizeBytes() != null && asset.getSizeBytes() > 0L) {
            storageQuotaService.releaseCommittedUsage(asset.getGroupId(), asset.getSizeBytes(), now);
        }

        asset.setStatus(MediaStatus.REJECTED);
        mediaAssetRepository.save(asset);

        markTriggerEventFinished(triggerEvent, now, safeReason);
        recordAudit(asset, "MEDIA_REJECTED_RETRY_EXHAUSTED", safeReason, now);
        recordLifecycleOutboxEvent(asset, EVENT_MEDIA_REJECTED, safeReason, triggerEvent.getCorrelationId(), now);
        return RetryDecision.RETRIES_EXHAUSTED_REJECTED;
    }

    /**
     * Records an operational audit marker when post-commit MinIO cleanup of a rejected object fails,
     * allowing orphaned rejected objects to be identified and retried safely without affecting quota.
     */
    @Transactional
    public void recordRejectedObjectCleanupFailure(UUID mediaAssetId, String errorType) {
        if (mediaAssetId == null) {
            return;
        }
        mediaAssetRepository.findById(mediaAssetId).ifPresent(asset -> {
            String safeError = (errorType == null || errorType.isBlank()) ? "StorageException" : errorType.trim();
            recordAudit(
                    asset,
                    "REJECTED_OBJECT_CLEANUP_FAILED",
                    "Post-commit rejected object cleanup failed (" + safeError + ")",
                    clock.instant()
            );
        });
    }

    private boolean isCommittedQuotaState(MediaStatus status) {
        return status == MediaStatus.UPLOADED
                || status == MediaStatus.PROCESSING
                || status == MediaStatus.FAILED_RETRYABLE;
    }

    private boolean isTerminalStatus(MediaStatus status) {
        return status == MediaStatus.READY
                || status == MediaStatus.REJECTED
                || status == MediaStatus.DELETED
                || status == MediaStatus.EXPIRED;
    }

    private void markTriggerEventFinished(OutboxEvent event, Instant now, String lastError) {
        event.setPublishedAt(now);
        event.setClaimToken(null);
        event.setLockedUntil(null);
        if (lastError != null) {
            event.setLastError(lastError);
        }
        outboxEventRepository.save(event);
    }

    private void recordAudit(MediaAsset asset, String action, String reason, Instant now) {
        MediaAuditLog auditLog = new MediaAuditLog();
        auditLog.setGroupId(asset.getGroupId());
        auditLog.setActorUserId(asset.getUploadedBy());
        auditLog.setAction(action);
        auditLog.setTargetType(UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET);
        auditLog.setTargetId(asset.getId());
        auditLog.setReason(reason);
        auditLog.setCreatedAt(now);
        mediaAuditLogRepository.save(auditLog);
    }

    private void recordLifecycleOutboxEvent(
            MediaAsset asset,
            String eventType,
            String reason,
            String inheritedCorrelationId,
            Instant now
    ) {
        if (outboxEventRepository.existsByAggregateTypeAndAggregateIdAndEventType(
                UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, asset.getId(), eventType)) {
            return;
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", eventType);
        payload.put("mediaAssetId", asset.getId().toString());
        payload.put("groupId", asset.getGroupId());
        payload.put("uploadedBy", asset.getUploadedBy());
        payload.put("status", asset.getStatus().name());
        payload.put("scanStatus", asset.getScanStatus().name());
        payload.put("contentType", asset.getContentType());
        payload.put("sizeBytes", asset.getSizeBytes());
        if (asset.getWidth() != null && asset.getHeight() != null) {
            payload.put("width", asset.getWidth());
            payload.put("height", asset.getHeight());
        }
        if (reason != null) {
            payload.put("reason", reason);
        }
        payload.put("occurredAt", now.toString());

        String normalizedCorrelationId = CorrelationIdSupport.normalizeIfValid(inheritedCorrelationId);
        if (normalizedCorrelationId == null) {
            normalizedCorrelationId = CorrelationIdSupport.currentFromMdc();
        }

        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setEventType(eventType);
        outboxEvent.setAggregateType(UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET);
        outboxEvent.setAggregateId(asset.getId());
        outboxEvent.setSchemaVersion(1);
        outboxEvent.setPayload(objectMapper.writeValueAsString(payload));
        outboxEvent.setCorrelationId(normalizedCorrelationId);
        outboxEvent.setRetryCount(0);
        outboxEvent.setNextAttemptAt(now);
        outboxEvent.setCreatedAt(now);
        outboxEventRepository.save(outboxEvent);
    }

    public record ClaimedProcessingTask(
            UUID outboxEventId,
            UUID claimToken,
            UUID mediaAssetId,
            String groupId,
            String objectKey,
            String bucketName,
            String originalFilename,
            String contentType,
            long sizeBytes,
            String existingChecksumSha256,
            String correlationId
    ) {
        public ClaimedProcessingTask(
                UUID outboxEventId,
                UUID claimToken,
                UUID mediaAssetId,
                String groupId,
                String objectKey,
                String bucketName,
                String originalFilename,
                String contentType,
                long sizeBytes,
                String existingChecksumSha256
        ) {
            this(outboxEventId, claimToken, mediaAssetId, groupId, objectKey, bucketName,
                    originalFilename, contentType, sizeBytes, existingChecksumSha256, null);
        }
    }

    public record UploadedThumbnailRecord(
            ThumbnailVariant variant,
            String objectKey,
            String bucketName,
            String contentType,
            int width,
            int height,
            long sizeBytes
    ) {
    }

    public enum CompletionCommitOutcome {
        COMMITTED,
        STALE_OR_ALREADY_HANDLED
    }

    public enum RetryDecision {
        RETRY_SCHEDULED,
        RETRIES_EXHAUSTED_REJECTED,
        IGNORED_STALE_CLAIM
    }
}
