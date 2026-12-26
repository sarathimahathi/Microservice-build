package com.circleup.media_service.grpc;

import com.circleup.media.moderation.v1.ApplyMediaModerationActionRequest;
import com.circleup.media.moderation.v1.ApplyMediaModerationActionResponse;
import com.circleup.media.moderation.v1.GetMediaModerationViewRequest;
import com.circleup.media.moderation.v1.GetMediaModerationViewResponse;
import com.circleup.media.moderation.v1.MediaModerationActionType;
import com.circleup.media.moderation.v1.MediaModerationOutcome;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaThumbnail;
import com.circleup.media_service.entity.ModerationEnforcementOutcome;
import com.circleup.media_service.entity.ProcessedModerationEvent;
import com.circleup.media_service.entity.ThumbnailStatus;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.repository.ProcessedModerationEventRepository;
import com.circleup.media_service.service.AdminEnforcementEvent;
import com.circleup.media_service.service.ModerationEnforcementService;
import com.circleup.media_service.service.ModerationEnforcementStateService;
import com.circleup.media_service.service.UploadCompletionService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Coordinates Media moderation gRPC reads and idempotent takedown commands while reusing
 * {@link ModerationEnforcementService} for transactional DB enforcement, quota release,
 * outbox emission, audit logging, and post-commit MinIO cleanup.
 */
@Service
public class MediaModerationGrpcDomainService {

    private static final String TARGET_TYPE_MEDIA = "MEDIA";
    private static final String INSTRUCTION_CONTENT_REMOVAL = "CONTENT_REMOVAL_REQUESTED";
    private static final String OUTBOX_EVENT_MEDIA_DELETED = "MEDIA_DELETED";

    private final MediaAssetRepository mediaAssetRepository;
    private final MediaThumbnailRepository mediaThumbnailRepository;
    private final ProcessedModerationEventRepository processedModerationEventRepository;
    private final MediaAuditLogRepository mediaAuditLogRepository;
    private final ModerationEnforcementService moderationEnforcementService;

    public MediaModerationGrpcDomainService(
            MediaAssetRepository mediaAssetRepository,
            MediaThumbnailRepository mediaThumbnailRepository,
            ProcessedModerationEventRepository processedModerationEventRepository,
            MediaAuditLogRepository mediaAuditLogRepository,
            ModerationEnforcementService moderationEnforcementService
    ) {
        this.mediaAssetRepository = mediaAssetRepository;
        this.mediaThumbnailRepository = mediaThumbnailRepository;
        this.processedModerationEventRepository = processedModerationEventRepository;
        this.mediaAuditLogRepository = mediaAuditLogRepository;
        this.moderationEnforcementService = moderationEnforcementService;
    }

    @Transactional(readOnly = true)
    public GetMediaModerationViewResponse getModerationView(GetMediaModerationViewRequest request) {
        if (request == null || !StringUtils.hasText(request.getMediaId())) {
            throw new IllegalArgumentException("media_id is required");
        }
        UUID mediaId = parseUuid(request.getMediaId(), "media_id");
        MediaAsset asset = mediaAssetRepository.findById(mediaId)
                .orElseThrow(() -> new ResourceNotFoundException("Media asset not found: " + mediaId));

        List<String> variants = mediaThumbnailRepository
                .findByMediaAssetIdAndStatus(mediaId, ThumbnailStatus.READY)
                .stream()
                .map(MediaThumbnail::getVariant)
                .map(Enum::name)
                .sorted()
                .toList();

        GetMediaModerationViewResponse.Builder builder = GetMediaModerationViewResponse.newBuilder()
                .setMediaId(asset.getId().toString())
                .setGroupId(safeString(asset.getGroupId()))
                .setUploadedBy(safeString(asset.getUploadedBy()))
                .setOriginalFilename(safeString(asset.getOriginalFilename()))
                .setContentType(safeString(asset.getContentType()))
                .setSizeBytes(asset.getSizeBytes() != null ? asset.getSizeBytes() : 0L)
                .setWidth(asset.getWidth() != null ? asset.getWidth() : 0)
                .setHeight(asset.getHeight() != null ? asset.getHeight() : 0)
                .setCaption(safeString(asset.getCaption()))
                .setStatus(asset.getStatus().name())
                .setScanStatus(asset.getScanStatus().name())
                .setCreatedAt(formatInstant(asset.getCreatedAt()))
                .setUpdatedAt(formatInstant(asset.getUpdatedAt()))
                .setDeletedAt(formatInstant(asset.getDeletedAt()));
        builder.addAllThumbnailVariants(variants);
        return builder.build();
    }

    /**
     * Applies moderation removal without opening a surrounding Spring transaction so that
     * {@link ModerationEnforcementService} commits PostgreSQL changes first and executes
     * MinIO object deletions strictly post-commit.
     */
    public ApplyMediaModerationActionResponse applyModerationAction(
            ApplyMediaModerationActionRequest request,
            String actorUserId,
            String correlationId
    ) {
        if (request == null) {
            throw new IllegalArgumentException("Request must not be null");
        }
        UUID operationId = parseUuid(request.getOperationId(), "operation_id");
        UUID reportId = parseUuid(request.getReportId(), "report_id");
        UUID mediaId = parseUuid(request.getMediaId(), "media_id");

        if (request.getActionType() != MediaModerationActionType.REMOVE_MEDIA) {
            throw new IllegalArgumentException("action_type must be REMOVE_MEDIA");
        }
        if (!StringUtils.hasText(request.getReason())) {
            throw new IllegalArgumentException("reason is required");
        }
        if (!StringUtils.hasText(actorUserId)) {
            throw new IllegalArgumentException("actorUserId is required");
        }

        Optional<ProcessedModerationEvent> existingReceipt = findReceiptByOperationId(operationId);
        if (existingReceipt.isPresent()) {
            return buildReplayResponse(existingReceipt.get(), operationId, mediaId);
        }

        if (!mediaAssetRepository.existsById(mediaId)) {
            throw new ResourceNotFoundException("Media asset not found: " + mediaId);
        }

        AdminEnforcementEvent event = new AdminEnforcementEvent(
                operationId,
                ModerationEnforcementStateService.ACTION_MEDIA_MODERATED_REMOVED,
                1,
                Instant.now(),
                TARGET_TYPE_MEDIA,
                mediaId,
                reportId,
                operationId,
                TARGET_TYPE_MEDIA,
                mediaId,
                mediaId.toString(),
                INSTRUCTION_CONTENT_REMOVAL,
                actorUserId.trim(),
                request.getReason().trim(),
                correlationId
        );

        moderationEnforcementService.process(event);

        ProcessedModerationEvent receipt = findReceiptByOperationId(operationId)
                .orElseThrow(() -> new IllegalStateException("Expected moderation receipt was not persisted for operation " + operationId));

        if (receipt.getOutcome() == ModerationEnforcementOutcome.ASSET_NOT_FOUND) {
            throw new ResourceNotFoundException("Media asset not found: " + mediaId);
        }

        return buildResponseFromReceipt(receipt, operationId, mediaId, false);
    }

    private Optional<ProcessedModerationEvent> findReceiptByOperationId(UUID operationId) {
        return processedModerationEventRepository.findByModerationActionId(operationId)
                .or(() -> processedModerationEventRepository.findByEventId(operationId));
    }

    private ApplyMediaModerationActionResponse buildReplayResponse(
            ProcessedModerationEvent existing,
            UUID operationId,
            UUID requestedMediaId
    ) {
        if (existing.getMediaAssetId() != null && !existing.getMediaAssetId().equals(requestedMediaId)) {
            throw new IllegalStateException("operation_id was already used for another media asset");
        }
        if (existing.getOutcome() == ModerationEnforcementOutcome.ASSET_NOT_FOUND) {
            throw new ResourceNotFoundException("Media asset not found: " + requestedMediaId);
        }
        return buildResponseFromReceipt(existing, operationId, requestedMediaId, true);
    }

    private ApplyMediaModerationActionResponse buildResponseFromReceipt(
            ProcessedModerationEvent receipt,
            UUID operationId,
            UUID mediaId,
            boolean idempotentReplay
    ) {
        MediaAsset asset = mediaAssetRepository.findById(mediaId)
                .orElseThrow(() -> new ResourceNotFoundException("Media asset not found: " + mediaId));

        MediaModerationOutcome grpcOutcome = switch (receipt.getOutcome()) {
            case REMOVED -> MediaModerationOutcome.REMOVED;
            case ALREADY_TERMINAL -> MediaModerationOutcome.ALREADY_TERMINAL;
            default -> throw new IllegalStateException("Unexpected moderation receipt outcome: " + receipt.getOutcome());
        };

        boolean cleanupFailed = grpcOutcome == MediaModerationOutcome.REMOVED
                && mediaAuditLogRepository.existsByTargetTypeAndTargetIdAndAction(
                        UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET,
                        mediaId,
                        ModerationEnforcementStateService.ACTION_MODERATED_CLEANUP_FAILED);

        boolean storageCleanupCompleted = grpcOutcome == MediaModerationOutcome.ALREADY_TERMINAL || !cleanupFailed;
        String outboxEventType = grpcOutcome == MediaModerationOutcome.REMOVED ? OUTBOX_EVENT_MEDIA_DELETED : "";

        return ApplyMediaModerationActionResponse.newBuilder()
                .setOperationId(operationId.toString())
                .setMediaId(asset.getId().toString())
                .setGroupId(safeString(asset.getGroupId()))
                .setCurrentStatus(asset.getStatus().name())
                .setOutcome(grpcOutcome)
                .setIdempotentReplay(idempotentReplay)
                .setStorageCleanupCompleted(storageCleanupCompleted)
                .setProcessedAt(formatInstant(receipt.getProcessedAt()))
                .setOutboxEventType(outboxEventType)
                .build();
    }

    private static UUID parseUuid(String raw, String fieldName) {
        if (!StringUtils.hasText(raw)) {
            throw new IllegalArgumentException(fieldName + " is required");
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(fieldName + " must be a valid UUID");
        }
    }

    private static String safeString(String value) {
        return value != null ? value : "";
    }

    private static String formatInstant(Instant instant) {
        return instant != null ? instant.toString() : "";
    }
}
