package com.circleup.media_service.service;

import com.circleup.media_service.config.CorrelationIdSupport;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.MediaThumbnail;
import com.circleup.media_service.entity.ModerationEnforcementOutcome;
import com.circleup.media_service.entity.OutboxEvent;
import com.circleup.media_service.entity.ProcessedModerationEvent;
import com.circleup.media_service.entity.UploadSession;
import com.circleup.media_service.entity.UploadSessionStatus;
import com.circleup.media_service.repository.AlbumItemRepository;
import com.circleup.media_service.repository.AlbumRepository;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.repository.ProcessedModerationEventRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Executes idempotent, transactional PostgreSQL takedowns for validated Admin moderation
 * {@code CONTENT_REMOVAL_REQUESTED} commands using consistent lock ordering:
 * {@code MediaAsset -> UploadSession -> Album (sorted UUID) -> StorageUsage -> Outbox/Audit/Receipt}.
 */
@Service
public class ModerationEnforcementStateService {

    public static final String ACTION_MEDIA_MODERATED_REMOVED = "MEDIA_MODERATED_REMOVED";
    public static final String ACTION_MODERATION_NOOP = "MODERATION_ENFORCEMENT_NOOP";
    public static final String ACTION_MODERATED_CLEANUP_FAILED = "MODERATED_OBJECT_CLEANUP_FAILED";

    private static final int MAX_REASON_LENGTH = 500;

    private final MediaAssetRepository mediaAssetRepository;
    private final UploadSessionRepository uploadSessionRepository;
    private final MediaThumbnailRepository mediaThumbnailRepository;
    private final AlbumRepository albumRepository;
    private final AlbumItemRepository albumItemRepository;
    private final StorageQuotaService storageQuotaService;
    private final OutboxEventRepository outboxEventRepository;
    private final MediaAuditLogRepository mediaAuditLogRepository;
    private final ProcessedModerationEventRepository processedModerationEventRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public ModerationEnforcementStateService(
            MediaAssetRepository mediaAssetRepository,
            UploadSessionRepository uploadSessionRepository,
            MediaThumbnailRepository mediaThumbnailRepository,
            AlbumRepository albumRepository,
            AlbumItemRepository albumItemRepository,
            StorageQuotaService storageQuotaService,
            OutboxEventRepository outboxEventRepository,
            MediaAuditLogRepository mediaAuditLogRepository,
            ProcessedModerationEventRepository processedModerationEventRepository,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.mediaAssetRepository = mediaAssetRepository;
        this.uploadSessionRepository = uploadSessionRepository;
        this.mediaThumbnailRepository = mediaThumbnailRepository;
        this.albumRepository = albumRepository;
        this.albumItemRepository = albumItemRepository;
        this.storageQuotaService = storageQuotaService;
        this.outboxEventRepository = outboxEventRepository;
        this.mediaAuditLogRepository = mediaAuditLogRepository;
        this.processedModerationEventRepository = processedModerationEventRepository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * Checks whether an enforcement delivery was already committed under either {@code eventId}
     * or {@code moderationActionId}.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean isAlreadyProcessed(UUID eventId, UUID moderationActionId) {
        return (eventId != null && processedModerationEventRepository.existsByEventId(eventId))
                || (moderationActionId != null
                    && processedModerationEventRepository.existsByModerationActionId(moderationActionId));
    }

    /**
     * Atomically applies moderator content removal inside a single database transaction and returns
     * MinIO object keys to delete strictly after transaction commit.
     */
    @Transactional
    public EnforcementCommitResult enforceRemoval(AdminEnforcementEvent event) {
        if (event == null) {
            throw new IllegalArgumentException("AdminEnforcementEvent must not be null");
        }

        if (processedModerationEventRepository.existsByEventId(event.eventId())
                || processedModerationEventRepository.existsByModerationActionId(event.moderationActionId())) {
            return EnforcementCommitResult.duplicate(event.targetMediaId());
        }

        Instant now = clock.instant();
        String sanitizedReason = sanitizeReason(event.reason());
        String normalizedCorrelationId = resolveCorrelationId(event.correlationId());

        MediaAsset asset = mediaAssetRepository.findByIdForUpdate(event.targetMediaId()).orElse(null);

        // Re-check after acquiring the asset row lock to handle concurrent duplicate deliveries cleanly
        if (processedModerationEventRepository.existsByEventId(event.eventId())
                || processedModerationEventRepository.existsByModerationActionId(event.moderationActionId())) {
            return EnforcementCommitResult.duplicate(event.targetMediaId());
        }

        if (asset == null) {
            saveReceipt(event, null, ModerationEnforcementOutcome.ASSET_NOT_FOUND, normalizedCorrelationId, now);
            recordAuditLog(
                    null,
                    event.actorId(),
                    ACTION_MODERATION_NOOP,
                    event.targetMediaId(),
                    sanitizedReason,
                    buildAuditMetadata(event, null, null, null, normalizedCorrelationId, "ASSET_NOT_FOUND"),
                    now
            );
            return EnforcementCommitResult.noStorageCleanup(
                    event.targetMediaId(), ModerationEnforcementOutcome.ASSET_NOT_FOUND);
        }

        MediaStatus previousStatus = asset.getStatus();
        if (isAlreadyTerminal(previousStatus)) {
            saveReceipt(event, asset.getId(), ModerationEnforcementOutcome.ALREADY_TERMINAL, normalizedCorrelationId, now);
            recordAuditLog(
                    asset.getGroupId(),
                    event.actorId(),
                    ACTION_MODERATION_NOOP,
                    asset.getId(),
                    sanitizedReason,
                    buildAuditMetadata(
                            event,
                            asset.getUploadedBy(),
                            previousStatus,
                            previousStatus,
                            normalizedCorrelationId,
                            "ALREADY_TERMINAL"
                    ),
                    now
            );
            return EnforcementCommitResult.noStorageCleanup(
                    asset.getId(), ModerationEnforcementOutcome.ALREADY_TERMINAL);
        }

        // 1. Lock & cancel active upload sessions (and release reservation only if PENDING_UPLOAD)
        long releasedReservedBytes = 0L;
        List<UploadSession> sessions = uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(asset.getId());
        for (UploadSession sessionRef : sessions) {
            UploadSession session = uploadSessionRepository.findByIdForUpdate(sessionRef.getId()).orElse(null);
            if (session == null) {
                continue;
            }
            long reserved = session.getReservedBytes() != null ? session.getReservedBytes() : 0L;
            if (previousStatus == MediaStatus.PENDING_UPLOAD && reserved > 0L) {
                releasedReservedBytes += reserved;
            }
            if (session.getStatus() == UploadSessionStatus.INITIATED
                    || session.getStatus() == UploadSessionStatus.UPLOADING) {
                session.setStatus(UploadSessionStatus.CANCELLED);
                session.setReservedBytes(0L);
                session.setLastError("Removed by moderation");
                session.setUpdatedAt(now);
                uploadSessionRepository.save(session);
            } else if (previousStatus == MediaStatus.PENDING_UPLOAD && reserved > 0L) {
                session.setReservedBytes(0L);
                session.setUpdatedAt(now);
                uploadSessionRepository.save(session);
            }
        }

        // 2. Clear album cover references and delete album associations (sorted album lock order)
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

        // 3. Release reserved OR committed quota (strictly mutually exclusive; StorageUsage locked last)
        if (previousStatus == MediaStatus.PENDING_UPLOAD) {
            if (releasedReservedBytes > 0L) {
                storageQuotaService.releaseReservation(asset.getGroupId(), releasedReservedBytes, now);
            }
        } else if (isCommittedQuotaState(previousStatus)) {
            if (asset.getSizeBytes() != null && asset.getSizeBytes() > 0L) {
                storageQuotaService.releaseCommittedUsage(asset.getGroupId(), asset.getSizeBytes(), now);
            }
        }

        // 4. Collect thumbnail keys and transition asset to MODERATED_REMOVED
        List<String> thumbnailKeys = mediaThumbnailRepository.findByMediaAssetId(asset.getId())
                .stream()
                .map(MediaThumbnail::getObjectKey)
                .filter(key -> key != null && !key.isBlank())
                .distinct()
                .toList();

        asset.setStatus(MediaStatus.MODERATED_REMOVED);
        asset.setDeletedAt(now);
        asset.setProcessingError(sanitizedReason);
        asset.setUpdatedAt(now);
        mediaAssetRepository.saveAndFlush(asset);

        // 5. Persist idempotency receipt, moderation audit entry, and MEDIA_DELETED outbox event atomically
        saveReceipt(event, asset.getId(), ModerationEnforcementOutcome.REMOVED, normalizedCorrelationId, now);

        recordAuditLog(
                asset.getGroupId(),
                event.actorId(),
                ACTION_MEDIA_MODERATED_REMOVED,
                asset.getId(),
                sanitizedReason,
                buildAuditMetadata(
                        event,
                        asset.getUploadedBy(),
                        previousStatus,
                        MediaStatus.MODERATED_REMOVED,
                        normalizedCorrelationId,
                        "REMOVED"
                ),
                now
        );

        recordModeratedOutboxEvent(asset, sanitizedReason, normalizedCorrelationId, now);

        return EnforcementCommitResult.removed(asset.getId(), asset.getObjectKey(), thumbnailKeys);
    }

    /**
     * Records an operational audit marker when post-commit MinIO deletion fails for a moderated asset,
     * leaving the committed DB takedown, quota release, and processed receipt untouched.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordCleanupFailure(
            AdminEnforcementEvent event,
            UUID mediaAssetId,
            int failedObjectCount,
            String errorType
    ) {
        if (mediaAssetId == null) {
            return;
        }
        MediaAsset asset = mediaAssetRepository.findById(mediaAssetId).orElse(null);
        String groupId = asset != null ? asset.getGroupId() : null;
        String safeError = (errorType == null || errorType.isBlank()) ? "StorageException" : errorType.trim();
        String actorId = event != null ? event.actorId() : "system-moderation";
        String correlationId = resolveCorrelationId(event != null ? event.correlationId() : null);

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("failedObjectCount", failedObjectCount);
        metadata.put("errorType", safeError);
        metadata.put("correlationId", correlationId);
        if (event != null) {
            metadata.put("eventId", event.eventId().toString());
            metadata.put("moderationActionId", event.moderationActionId().toString());
            metadata.put("reportId", event.reportId().toString());
        }

        recordAuditLog(
                groupId,
                actorId,
                ACTION_MODERATED_CLEANUP_FAILED,
                mediaAssetId,
                "Post-commit MinIO cleanup failed for " + failedObjectCount + " object(s) (" + safeError + ")",
                metadata,
                clock.instant()
        );
    }

    private void saveReceipt(
            AdminEnforcementEvent event,
            UUID resolvedAssetId,
            ModerationEnforcementOutcome outcome,
            String correlationId,
            Instant processedAt
    ) {
        ProcessedModerationEvent receipt = new ProcessedModerationEvent();
        receipt.setEventId(event.eventId());
        receipt.setModerationActionId(event.moderationActionId());
        receipt.setReportId(event.reportId());
        receipt.setTargetMediaId(event.rawTargetMediaId());
        receipt.setMediaAssetId(resolvedAssetId);
        receipt.setActorId(event.actorId());
        receipt.setEnforcementInstruction(event.enforcementInstruction());
        receipt.setOutcome(outcome);
        receipt.setCorrelationId(correlationId);
        receipt.setProcessedAt(processedAt);
        processedModerationEventRepository.saveAndFlush(receipt);
    }

    private void recordAuditLog(
            String groupId,
            String actorId,
            String action,
            UUID targetId,
            String reason,
            Map<String, Object> metadata,
            Instant createdAt
    ) {
        MediaAuditLog auditLog = new MediaAuditLog();
        auditLog.setGroupId(groupId);
        auditLog.setActorUserId(actorId);
        auditLog.setAction(action);
        auditLog.setTargetType(UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET);
        auditLog.setTargetId(targetId);
        auditLog.setReason(reason);
        if (metadata != null && !metadata.isEmpty()) {
            auditLog.setMetadata(objectMapper.writeValueAsString(metadata));
        }
        auditLog.setCreatedAt(createdAt);
        mediaAuditLogRepository.save(auditLog);
    }

    private void recordModeratedOutboxEvent(
            MediaAsset asset,
            String sanitizedReason,
            String correlationId,
            Instant now
    ) {
        if (outboxEventRepository.existsByAggregateTypeAndAggregateIdAndEventType(
                UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET,
                asset.getId(),
                MediaManagementStateService.EVENT_MEDIA_DELETED)) {
            return;
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", MediaManagementStateService.EVENT_MEDIA_DELETED);
        payload.put("mediaAssetId", asset.getId().toString());
        payload.put("groupId", asset.getGroupId());
        payload.put("uploadedBy", asset.getUploadedBy());
        payload.put("status", asset.getStatus().name());
        payload.put("scanStatus", asset.getScanStatus().name());
        payload.put("contentType", asset.getContentType());
        payload.put("sizeBytes", asset.getSizeBytes());
        payload.put("reason", sanitizedReason);
        payload.put("occurredAt", now.toString());

        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setEventType(MediaManagementStateService.EVENT_MEDIA_DELETED);
        outboxEvent.setAggregateType(UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET);
        outboxEvent.setAggregateId(asset.getId());
        outboxEvent.setSchemaVersion(1);
        outboxEvent.setPayload(objectMapper.writeValueAsString(payload));
        outboxEvent.setCorrelationId(correlationId);
        outboxEvent.setRetryCount(0);
        outboxEvent.setNextAttemptAt(now);
        outboxEvent.setCreatedAt(now);
        outboxEventRepository.save(outboxEvent);
    }

    private Map<String, Object> buildAuditMetadata(
            AdminEnforcementEvent event,
            String uploadedBy,
            MediaStatus previousStatus,
            MediaStatus newStatus,
            String correlationId,
            String outcome
    ) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("eventId", event.eventId().toString());
        metadata.put("moderationActionId", event.moderationActionId().toString());
        metadata.put("reportId", event.reportId().toString());
        metadata.put("actorId", event.actorId());
        metadata.put("enforcementInstruction", event.enforcementInstruction());
        metadata.put("outcome", outcome);
        metadata.put("correlationId", correlationId);
        if (uploadedBy != null) {
            metadata.put("uploadedBy", uploadedBy);
        }
        if (previousStatus != null) {
            metadata.put("previousStatus", previousStatus.name());
        }
        if (newStatus != null) {
            metadata.put("newStatus", newStatus.name());
        }
        return metadata;
    }

    private boolean isCommittedQuotaState(MediaStatus status) {
        return status == MediaStatus.UPLOADED
                || status == MediaStatus.PROCESSING
                || status == MediaStatus.FAILED_RETRYABLE
                || status == MediaStatus.READY;
    }

    private boolean isAlreadyTerminal(MediaStatus status) {
        return status == MediaStatus.DELETED
                || status == MediaStatus.REJECTED
                || status == MediaStatus.EXPIRED
                || status == MediaStatus.MODERATED_REMOVED;
    }

    private String sanitizeReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return "Removed by moderation";
        }
        StringBuilder cleaned = new StringBuilder(Math.min(reason.length(), MAX_REASON_LENGTH));
        String trimmed = reason.trim();
        for (int i = 0; i < trimmed.length() && cleaned.length() < MAX_REASON_LENGTH; i++) {
            char ch = trimmed.charAt(i);
            if (ch == '\0' || ((ch < 0x20 || ch == 0x7F) && ch != ' ')) {
                cleaned.append(' ');
            } else {
                cleaned.append(ch);
            }
        }
        String normalized = cleaned.toString().trim();
        return normalized.isEmpty() ? "Removed by moderation" : normalized;
    }

    private String resolveCorrelationId(String candidate) {
        String valid = CorrelationIdSupport.normalizeIfValid(candidate);
        if (valid != null) {
            return valid;
        }
        return CorrelationIdSupport.currentOrGenerate();
    }

    public record EnforcementCommitResult(
            boolean cleanupRequired,
            boolean duplicateDelivery,
            ModerationEnforcementOutcome outcome,
            UUID mediaAssetId,
            String originalObjectKey,
            List<String> thumbnailObjectKeys
    ) {
        public static EnforcementCommitResult removed(
                UUID mediaAssetId,
                String originalObjectKey,
                List<String> thumbnailObjectKeys
        ) {
            return new EnforcementCommitResult(
                    true,
                    false,
                    ModerationEnforcementOutcome.REMOVED,
                    mediaAssetId,
                    originalObjectKey,
                    thumbnailObjectKeys == null ? List.of() : List.copyOf(thumbnailObjectKeys)
            );
        }

        public static EnforcementCommitResult noStorageCleanup(
                UUID mediaAssetId,
                ModerationEnforcementOutcome outcome
        ) {
            return new EnforcementCommitResult(false, false, outcome, mediaAssetId, null, List.of());
        }

        public static EnforcementCommitResult duplicate(UUID mediaAssetId) {
            return new EnforcementCommitResult(false, true, null, mediaAssetId, null, List.of());
        }
    }
}
