package com.circleup.media_service.service;

import com.circleup.media_service.config.UploadProperties;
import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.UploadSession;
import com.circleup.media_service.entity.UploadSessionStatus;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.security.ActorIdentityValidator;
import com.circleup.media_service.security.GroupAuthorizationClient;
import com.circleup.media_service.security.GroupAuthorizationContract.GroupMediaLimits;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestrates creation of media upload intents: verifies group authorization, validates upload metadata,
 * reserves group storage quota under a pessimistic row lock, persists pending media and session records
 * transactionally, and generates a short-lived presigned MinIO POST policy.
 *
 * <p>Security note: even with presigned POST enforcing bucket, key, {@code Content-Type}, and
 * {@code content-length-range}, the future upload-completion workflow must independently verify actual
 * MinIO object size, {@link ImageValidationService} content/dimensions, {@link ClamAvScanService}
 * scan result, and final quota reconciliation before marking any asset {@code READY}.
 */
@Service
public class UploadSessionService {

    private static final Logger log = LoggerFactory.getLogger(UploadSessionService.class);
    private static final int MAX_GROUP_ID_LENGTH = 100;
    private static final int MAX_FILENAME_LENGTH = 255;
    private static final Pattern SAFE_GROUP_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]+$");

    private final MediaAssetRepository mediaAssetRepository;
    private final UploadSessionRepository uploadSessionRepository;
    private final StorageQuotaService storageQuotaService;
    private final MediaAuditLogRepository mediaAuditLogRepository;
    private final ImageValidationService imageValidationService;
    private final MinioStorageService minioStorageService;
    private final GroupAuthorizationClient groupAuthorizationClient;
    private final UploadProperties uploadProperties;
    private final Clock clock;

    @Autowired
    public UploadSessionService(
            MediaAssetRepository mediaAssetRepository,
            UploadSessionRepository uploadSessionRepository,
            StorageQuotaService storageQuotaService,
            MediaAuditLogRepository mediaAuditLogRepository,
            ImageValidationService imageValidationService,
            MinioStorageService minioStorageService,
            GroupAuthorizationClient groupAuthorizationClient,
            UploadProperties uploadProperties,
            Clock clock
    ) {
        this.mediaAssetRepository = mediaAssetRepository;
        this.uploadSessionRepository = uploadSessionRepository;
        this.storageQuotaService = storageQuotaService;
        this.mediaAuditLogRepository = mediaAuditLogRepository;
        this.imageValidationService = imageValidationService;
        this.minioStorageService = minioStorageService;
        this.groupAuthorizationClient = groupAuthorizationClient;
        this.uploadProperties = uploadProperties;
        this.clock = clock;
    }

    public UploadSessionService(
            MediaAssetRepository mediaAssetRepository,
            UploadSessionRepository uploadSessionRepository,
            StorageUsageRepository storageUsageRepository,
            MediaAuditLogRepository mediaAuditLogRepository,
            ImageValidationService imageValidationService,
            MinioStorageService minioStorageService,
            GroupAuthorizationClient groupAuthorizationClient,
            UploadProperties uploadProperties,
            Clock clock
    ) {
        this(
                mediaAssetRepository,
                uploadSessionRepository,
                new StorageQuotaService(storageUsageRepository, groupAuthorizationClient, clock),
                mediaAuditLogRepository,
                imageValidationService,
                minioStorageService,
                groupAuthorizationClient,
                uploadProperties,
                clock
        );
    }

    /**
     * Authorizes the actor, validates upload intent metadata, reserves group quota under lock,
     * persists pending media/session records, and issues a short-lived presigned POST upload policy.
     * Any storage or persistence failure rolls back the entire transaction.
     */
    @Transactional
    public UploadIntentResponse createUploadIntent(
            String groupId,
            String actorUserId,
            CreateUploadIntentRequest request
    ) {
        String normalizedActorId = ActorIdentityValidator.validateAndNormalize(actorUserId);
        String normalizedGroupId = validateGroupId(groupId);
        if (request == null) {
            throw new IllegalArgumentException("Upload intent request must not be null");
        }
        String sanitizedFilename = validateAndSanitizeFilename(request.originalFilename());
        long expectedSizeBytes = request.expectedSizeBytes() != null ? request.expectedSizeBytes() : 0L;

        // Authorization always runs before metadata checks, quota mutation, DB writes, or policy signing.
        groupAuthorizationClient.verifyUploadPermission(normalizedGroupId, normalizedActorId);
        GroupMediaLimits limits = groupAuthorizationClient.getResolvedMediaLimits(normalizedGroupId);
        Long groupMaxImageBytes = limits != null ? limits.maxImageBytes() : null;
        Long groupMaxStorageBytes = limits != null ? limits.maxStorageBytes() : null;
        long effectiveMaxImageBytes = groupMaxImageBytes != null
                ? Math.min(ImageValidationService.MAX_FILE_SIZE_BYTES, groupMaxImageBytes)
                : ImageValidationService.MAX_FILE_SIZE_BYTES;

        SupportedImageFormat format = groupMaxImageBytes != null
                ? imageValidationService.validateUploadMetadata(
                        sanitizedFilename,
                        request.contentType(),
                        expectedSizeBytes,
                        effectiveMaxImageBytes
                )
                : imageValidationService.validateUploadMetadata(
                        sanitizedFilename,
                        request.contentType(),
                        expectedSizeBytes
                );
        String canonicalContentType = format.getMimeType();

        Instant now = clock.instant();
        if (groupMaxStorageBytes != null) {
            storageQuotaService.reserveQuota(normalizedGroupId, expectedSizeBytes, groupMaxStorageBytes, now);
        } else {
            storageQuotaService.reserveQuota(normalizedGroupId, expectedSizeBytes, now);
        }

        String objectKey = minioStorageService.generateOpaqueObjectKey("groups/" + normalizedGroupId + "/originals");
        Duration expiry = Duration.ofSeconds(uploadProperties.getSessionExpirySeconds());
        Instant expiresAt = now.plus(expiry);

        MediaAsset asset = new MediaAsset();
        asset.setGroupId(normalizedGroupId);
        asset.setUploadedBy(normalizedActorId);
        asset.setObjectKey(objectKey);
        asset.setBucketName(minioStorageService.getBucketName());
        asset.setOriginalFilename(sanitizedFilename);
        asset.setContentType(canonicalContentType);
        asset.setSizeBytes(expectedSizeBytes);
        asset.setCaption(normalizeCaption(request.caption()));
        asset.setStatus(MediaStatus.PENDING_UPLOAD);
        asset.setScanStatus(ScanStatus.PENDING);
        asset.setCreatedAt(now);
        asset.setUpdatedAt(now);
        MediaAsset savedAsset = mediaAssetRepository.save(asset);

        UploadSession session = new UploadSession();
        session.setMediaAsset(savedAsset);
        session.setGroupId(normalizedGroupId);
        session.setUserId(normalizedActorId);
        session.setObjectKey(objectKey);
        session.setExpectedContentType(canonicalContentType);
        session.setExpectedSizeBytes(expectedSizeBytes);
        session.setReservedBytes(expectedSizeBytes);
        session.setStatus(UploadSessionStatus.INITIATED);
        session.setAttemptCount(0);
        session.setExpiresAt(expiresAt);
        session.setCreatedAt(now);
        session.setUpdatedAt(now);
        UploadSession savedSession = uploadSessionRepository.save(session);

        MediaAuditLog auditLog = new MediaAuditLog();
        auditLog.setGroupId(normalizedGroupId);
        auditLog.setActorUserId(normalizedActorId);
        auditLog.setAction("UPLOAD_INTENT_CREATED");
        auditLog.setTargetType("UPLOAD_SESSION");
        auditLog.setTargetId(savedSession.getId());
        auditLog.setCreatedAt(now);
        mediaAuditLogRepository.save(auditLog);

        MinioStorageService.PresignedPostUpload postUpload = minioStorageService.generatePresignedPostUpload(
                objectKey,
                canonicalContentType,
                1L,
                effectiveMaxImageBytes,
                expiry
        );

        log.info("Created upload session {} for media {} in group {} ({} bytes, expiresAt={})",
                savedSession.getId(), savedAsset.getId(), normalizedGroupId, expectedSizeBytes, expiresAt);

        return new UploadIntentResponse(
                savedSession.getId(),
                savedAsset.getId(),
                normalizedGroupId,
                savedSession.getStatus(),
                savedAsset.getStatus(),
                canonicalContentType,
                expectedSizeBytes,
                postUpload.uploadUrl(),
                "POST",
                postUpload.formFields(),
                expiresAt,
                now
        );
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

    private String validateAndSanitizeFilename(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            throw new IllegalArgumentException("originalFilename must not be blank");
        }
        String trimmed = originalFilename.trim();
        if (trimmed.length() > MAX_FILENAME_LENGTH) {
            throw new IllegalArgumentException("originalFilename exceeds maximum length of " + MAX_FILENAME_LENGTH);
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch < 0x20 || ch == 0x7F) {
                throw new IllegalArgumentException("originalFilename must not contain control characters");
            }
        }
        if (trimmed.contains("/") || trimmed.contains("\\") || trimmed.contains("..")) {
            throw new IllegalArgumentException("originalFilename must not contain path separators or traversal characters");
        }
        return trimmed;
    }

    private String normalizeCaption(String caption) {
        if (caption == null) {
            return null;
        }
        String trimmed = caption.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > 500) {
            throw new IllegalArgumentException("caption exceeds maximum length of 500 characters");
        }
        return trimmed;
    }
}
