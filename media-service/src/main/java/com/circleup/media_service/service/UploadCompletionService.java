package com.circleup.media_service.service;

import com.circleup.media_service.config.CorrelationIdSupport;
import com.circleup.media_service.dto.CompleteUploadRequest;
import com.circleup.media_service.dto.CompleteUploadResponse;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.OutboxEvent;
import com.circleup.media_service.entity.UploadSession;
import com.circleup.media_service.entity.UploadSessionStatus;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.InvalidImageException;
import com.circleup.media_service.exception.InvalidImageException.ErrorCode;
import com.circleup.media_service.exception.InvalidUploadStateException;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.exception.UploadSessionExpiredException;
import com.circleup.media_service.exception.UploadVerificationException;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.security.ActorIdentityValidator;
import com.circleup.media_service.security.GroupAuthorizationClient;
import com.circleup.media_service.security.GroupAuthorizationContract.GroupMediaLimits;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Verifies uploaded objects in MinIO, transitions {@code PENDING_UPLOAD -> UPLOADED},
 * reconciles group storage quota, records audit history, and writes a transactional
 * {@code MEDIA_UPLOAD_COMPLETED} outbox event for downstream validation/scanning/thumbnail processing.
 */
@Service
public class UploadCompletionService {

    public static final String EVENT_MEDIA_UPLOAD_COMPLETED = "MEDIA_UPLOAD_COMPLETED";
    public static final String AGGREGATE_TYPE_MEDIA_ASSET = "MEDIA_ASSET";

    private static final Logger log = LoggerFactory.getLogger(UploadCompletionService.class);

    private final MediaAssetRepository mediaAssetRepository;
    private final UploadSessionRepository uploadSessionRepository;
    private final StorageQuotaService storageQuotaService;
    private final MediaAuditLogRepository mediaAuditLogRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final MinioStorageService minioStorageService;
    private final GroupAuthorizationClient groupAuthorizationClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public UploadCompletionService(
            MediaAssetRepository mediaAssetRepository,
            UploadSessionRepository uploadSessionRepository,
            StorageQuotaService storageQuotaService,
            MediaAuditLogRepository mediaAuditLogRepository,
            OutboxEventRepository outboxEventRepository,
            MinioStorageService minioStorageService,
            GroupAuthorizationClient groupAuthorizationClient,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.mediaAssetRepository = mediaAssetRepository;
        this.uploadSessionRepository = uploadSessionRepository;
        this.storageQuotaService = storageQuotaService;
        this.mediaAuditLogRepository = mediaAuditLogRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.minioStorageService = minioStorageService;
        this.groupAuthorizationClient = groupAuthorizationClient;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public UploadCompletionService(
            MediaAssetRepository mediaAssetRepository,
            UploadSessionRepository uploadSessionRepository,
            StorageUsageRepository storageUsageRepository,
            MediaAuditLogRepository mediaAuditLogRepository,
            OutboxEventRepository outboxEventRepository,
            MinioStorageService minioStorageService,
            GroupAuthorizationClient groupAuthorizationClient,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this(
                mediaAssetRepository,
                uploadSessionRepository,
                new StorageQuotaService(storageUsageRepository, groupAuthorizationClient, clock),
                mediaAuditLogRepository,
                outboxEventRepository,
                minioStorageService,
                groupAuthorizationClient,
                objectMapper,
                clock
        );
    }

    /**
     * Completes an upload session after verifying session ownership, expiry, lifecycle state,
     * and server-side MinIO object metadata ({@code statObject}).
     */
    @Transactional
    public CompleteUploadResponse completeUpload(
            UUID mediaId,
            String actorUserId,
            CompleteUploadRequest request
    ) {
        String normalizedActorId = ActorIdentityValidator.validateAndNormalize(actorUserId);
        if (mediaId == null) {
            throw new IllegalArgumentException("mediaId must not be null");
        }

        MediaAsset asset = mediaAssetRepository.findByIdForUpdate(mediaId)
                .orElseThrow(() -> new ResourceNotFoundException("Media asset was not found"));

        UploadSession session = resolveSessionForAsset(mediaId, request);

        if (!normalizedActorId.equals(session.getUserId()) || !normalizedActorId.equals(asset.getUploadedBy())) {
            throw new GroupAccessDeniedException("Authenticated actor does not own this upload session");
        }

        if (groupAuthorizationClient == null) {
            throw new AuthorizationServiceException("Group authorization integration is not yet configured");
        }
        groupAuthorizationClient.verifyUploadPermission(asset.getGroupId(), normalizedActorId);
        GroupMediaLimits limits = groupAuthorizationClient.getResolvedMediaLimits(asset.getGroupId());
        Long groupMaxImageBytes = limits != null ? limits.maxImageBytes() : null;
        Long groupMaxStorageBytes = limits != null ? limits.maxStorageBytes() : null;

        if (asset.getStatus() == MediaStatus.UPLOADED && session.getStatus() == UploadSessionStatus.COMPLETED) {
            return toResponse(asset, session);
        }

        if (asset.getStatus() != MediaStatus.PENDING_UPLOAD
                || (session.getStatus() != UploadSessionStatus.INITIATED
                    && session.getStatus() != UploadSessionStatus.UPLOADING)) {
            throw new InvalidUploadStateException(
                    "Upload is not eligible for completion in state "
                            + asset.getStatus() + " / " + session.getStatus()
            );
        }

        Instant now = clock.instant();
        if (!session.getExpiresAt().isAfter(now)) {
            throw new UploadSessionExpiredException("Upload session has expired and cannot be completed");
        }

        if (!session.getObjectKey().equals(asset.getObjectKey())) {
            throw new IllegalStateException("Upload session object key does not match media asset");
        }

        MinioStorageService.StoredObjectMetadata stored = minioStorageService.statObject(session.getObjectKey());
        SupportedImageFormat verifiedFormat = verifyStoredObjectMetadata(stored, session);
        if (groupMaxImageBytes != null
                && stored.sizeBytes() > Math.min(ImageValidationService.MAX_FILE_SIZE_BYTES, groupMaxImageBytes)) {
            throw new InvalidImageException(
                    ErrorCode.FILE_TOO_LARGE,
                    "Uploaded image exceeds group image size limit"
            );
        }

        if (groupMaxStorageBytes != null) {
            storageQuotaService.reconcileCompletedUpload(
                    asset.getGroupId(),
                    session.getReservedBytes(),
                    stored.sizeBytes(),
                    groupMaxStorageBytes,
                    now
            );
        } else {
            storageQuotaService.reconcileCompletedUpload(
                    asset.getGroupId(),
                    session.getReservedBytes(),
                    stored.sizeBytes(),
                    now
            );
        }

        asset.setSizeBytes(stored.sizeBytes());
        asset.setContentType(verifiedFormat.getMimeType());
        if (stored.checksumSha256() != null) {
            asset.setChecksumSha256(stored.checksumSha256());
        }
        asset.setStatus(MediaStatus.UPLOADED);
        asset.setUpdatedAt(now);
        MediaAsset savedAsset = mediaAssetRepository.save(asset);

        session.setStatus(UploadSessionStatus.COMPLETED);
        session.setReservedBytes(0L);
        session.setCompletedAt(now);
        session.setUpdatedAt(now);
        UploadSession savedSession = uploadSessionRepository.save(session);

        MediaAuditLog auditLog = new MediaAuditLog();
        auditLog.setGroupId(savedAsset.getGroupId());
        auditLog.setActorUserId(normalizedActorId);
        auditLog.setAction("UPLOAD_COMPLETED");
        auditLog.setTargetType(AGGREGATE_TYPE_MEDIA_ASSET);
        auditLog.setTargetId(savedAsset.getId());
        auditLog.setCreatedAt(now);
        mediaAuditLogRepository.save(auditLog);

        recordCompletionOutboxEvent(savedAsset, savedSession, now);

        log.info("Completed upload for media {} (session={}, group={}, bytes={})",
                savedAsset.getId(), savedSession.getId(), savedAsset.getGroupId(), savedAsset.getSizeBytes());

        return toResponse(savedAsset, savedSession);
    }

    private UploadSession resolveSessionForAsset(UUID mediaId, CompleteUploadRequest request) {
        List<UploadSession> sessions = uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(mediaId);
        if (sessions.isEmpty()) {
            throw new ResourceNotFoundException("Upload session for media asset was not found");
        }
        if (request != null && request.uploadSessionId() != null) {
            return sessions.stream()
                    .filter(s -> s.getId().equals(request.uploadSessionId()))
                    .findFirst()
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Specified upload session was not found for media asset"
                    ));
        }
        return sessions.getFirst();
    }

    private SupportedImageFormat verifyStoredObjectMetadata(
            MinioStorageService.StoredObjectMetadata stored,
            UploadSession session
    ) {
        if (stored == null) {
            throw new UploadVerificationException("Unable to inspect uploaded object metadata");
        }
        if (stored.sizeBytes() <= 0) {
            throw new UploadVerificationException("Uploaded object must not be empty");
        }
        if (stored.sizeBytes() > ImageValidationService.MAX_FILE_SIZE_BYTES) {
            throw new InvalidImageException(
                    ErrorCode.FILE_TOO_LARGE,
                    "Uploaded object exceeds maximum allowed size of " + ImageValidationService.MAX_FILE_SIZE_BYTES + " bytes"
            );
        }
        if (stored.sizeBytes() != session.getExpectedSizeBytes()) {
            throw new UploadVerificationException(
                    "Uploaded object size (" + stored.sizeBytes()
                            + " bytes) does not match expected upload size ("
                            + session.getExpectedSizeBytes() + " bytes)"
            );
        }

        SupportedImageFormat expectedFormat = SupportedImageFormat.fromMimeType(session.getExpectedContentType())
                .orElseThrow(() -> new IllegalStateException("Invalid expected content type stored on upload session"));
        SupportedImageFormat storedFormat = SupportedImageFormat.fromMimeType(stored.contentType())
                .orElseThrow(() -> new UploadVerificationException(
                        "Stored object content type does not match a supported image format"
                ));
        if (storedFormat != expectedFormat) {
            throw new UploadVerificationException(
                    "Stored object content type (" + storedFormat.getMimeType()
                            + ") does not match expected upload session MIME type ("
                            + expectedFormat.getMimeType() + ")"
            );
        }
        return expectedFormat;
    }

    private void recordCompletionOutboxEvent(MediaAsset asset, UploadSession session, Instant now) {
        if (outboxEventRepository.existsByAggregateTypeAndAggregateIdAndEventType(
                AGGREGATE_TYPE_MEDIA_ASSET, asset.getId(), EVENT_MEDIA_UPLOAD_COMPLETED)) {
            return;
        }

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("eventType", EVENT_MEDIA_UPLOAD_COMPLETED);
        eventPayload.put("mediaAssetId", asset.getId().toString());
        eventPayload.put("uploadSessionId", session.getId().toString());
        eventPayload.put("groupId", asset.getGroupId());
        eventPayload.put("uploadedBy", asset.getUploadedBy());
        eventPayload.put("contentType", asset.getContentType());
        eventPayload.put("sizeBytes", asset.getSizeBytes());
        eventPayload.put("status", asset.getStatus().name());
        eventPayload.put("scanStatus", asset.getScanStatus().name());
        eventPayload.put("completedAt", now.toString());

        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setEventType(EVENT_MEDIA_UPLOAD_COMPLETED);
        outboxEvent.setAggregateType(AGGREGATE_TYPE_MEDIA_ASSET);
        outboxEvent.setAggregateId(asset.getId());
        outboxEvent.setSchemaVersion(1);
        outboxEvent.setPayload(objectMapper.writeValueAsString(eventPayload));
        outboxEvent.setCorrelationId(CorrelationIdSupport.currentOrGenerate());
        outboxEvent.setRetryCount(0);
        outboxEvent.setNextAttemptAt(now);
        outboxEvent.setCreatedAt(now);
        outboxEventRepository.save(outboxEvent);
    }

    private CompleteUploadResponse toResponse(MediaAsset asset, UploadSession session) {
        return new CompleteUploadResponse(
                asset.getId(),
                session.getId(),
                asset.getGroupId(),
                asset.getStatus(),
                asset.getScanStatus(),
                session.getStatus(),
                asset.getContentType(),
                asset.getSizeBytes(),
                asset.getChecksumSha256(),
                session.getCompletedAt(),
                asset.getUpdatedAt()
        );
    }
}
