package com.circleup.media_service.service;

import com.circleup.media_service.config.UploadProperties;
import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.StorageUsage;
import com.circleup.media_service.entity.UploadSession;
import com.circleup.media_service.entity.UploadSessionStatus;
import com.circleup.media_service.exception.AuthenticationRequiredException;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.InvalidImageException;
import com.circleup.media_service.exception.InvalidImageException.ErrorCode;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.exception.StorageQuotaExceededException;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import com.circleup.media_service.security.GroupAuthorizationContract;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UploadSessionServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-24T08:00:00Z");

    @Mock
    private MediaAssetRepository mediaAssetRepository;
    @Mock
    private UploadSessionRepository uploadSessionRepository;
    @Mock
    private StorageUsageRepository storageUsageRepository;
    @Mock
    private MediaAuditLogRepository mediaAuditLogRepository;
    @Mock
    private MinioStorageService minioStorageService;
    @Mock
    private GroupAuthorizationClient groupAuthorizationClient;

    private ImageValidationService imageValidationService;
    private UploadProperties uploadProperties;
    private UploadSessionService uploadSessionService;

    @BeforeEach
    void setUp() {
        imageValidationService = new ImageValidationService();
        uploadProperties = new UploadProperties();
        uploadProperties.setSessionExpirySeconds(300);

        uploadSessionService = new UploadSessionService(
                mediaAssetRepository,
                uploadSessionRepository,
                storageUsageRepository,
                mediaAuditLogRepository,
                imageValidationService,
                minioStorageService,
                groupAuthorizationClient,
                uploadProperties,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );

        lenient().when(minioStorageService.getBucketName()).thenReturn("circleup-media");
    }

    @Test
    void createsValidPresignedPostUploadIntentWithConsistentClockAndReservedQuota() throws Exception {
        UUID assetId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        String opaqueKey = "groups/group-1/originals/" + UUID.randomUUID();
        StorageUsage usage = new StorageUsage();
        usage.setGroupId("group-1");

        when(storageUsageRepository.findByGroupIdForUpdate("group-1")).thenReturn(Optional.of(usage));
        when(storageUsageRepository.save(any(StorageUsage.class))).thenAnswer(inv -> inv.getArgument(0));
        when(minioStorageService.generateOpaqueObjectKey("groups/group-1/originals")).thenReturn(opaqueKey);
        when(mediaAssetRepository.save(any(MediaAsset.class))).thenAnswer(inv -> {
            MediaAsset asset = inv.getArgument(0);
            setId(asset, assetId);
            return asset;
        });
        when(uploadSessionRepository.save(any(UploadSession.class))).thenAnswer(inv -> {
            UploadSession session = inv.getArgument(0);
            setId(session, sessionId);
            return session;
        });
        when(minioStorageService.generatePresignedPostUpload(
                opaqueKey,
                "image/jpeg",
                1L,
                ImageValidationService.MAX_FILE_SIZE_BYTES,
                Duration.ofSeconds(300)))
                .thenReturn(new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media",
                        Map.of(
                                "key", opaqueKey,
                                "Content-Type", "image/jpeg",
                                "policy", "base64-policy",
                                "x-amz-signature", "sig"
                        )
                ));

        UploadIntentResponse response = uploadSessionService.createUploadIntent(
                "group-1",
                "user-1",
                new CreateUploadIntentRequest("beach.jpg", "IMAGE/JPEG", 1024L, "Trip photo")
        );

        assertThat(response.uploadSessionId()).isEqualTo(sessionId);
        assertThat(response.mediaAssetId()).isEqualTo(assetId);
        assertThat(response.groupId()).isEqualTo("group-1");
        assertThat(response.status()).isEqualTo(UploadSessionStatus.INITIATED);
        assertThat(response.mediaStatus()).isEqualTo(MediaStatus.PENDING_UPLOAD);
        assertThat(response.expectedContentType()).isEqualTo("image/jpeg");
        assertThat(response.expectedSizeBytes()).isEqualTo(1024L);
        assertThat(response.uploadUrl()).isEqualTo("http://localhost:9000/circleup-media");
        assertThat(response.uploadMethod()).isEqualTo("POST");
        assertThat(response.formFields())
                .containsEntry("key", opaqueKey)
                .containsEntry("Content-Type", "image/jpeg")
                .containsEntry("policy", "base64-policy")
                .containsEntry("x-amz-signature", "sig");
        assertThat(response.createdAt()).isEqualTo(FIXED_NOW);
        assertThat(response.expiresAt()).isEqualTo(FIXED_NOW.plusSeconds(300));

        verify(storageUsageRepository).ensureGroupRowExists("group-1");
        verify(storageUsageRepository).findByGroupIdForUpdate("group-1");

        ArgumentCaptor<MediaAsset> assetCaptor = ArgumentCaptor.forClass(MediaAsset.class);
        verify(mediaAssetRepository).save(assetCaptor.capture());
        MediaAsset savedAsset = assetCaptor.getValue();
        assertThat(savedAsset.getStatus()).isEqualTo(MediaStatus.PENDING_UPLOAD);
        assertThat(savedAsset.getScanStatus()).isEqualTo(ScanStatus.PENDING);
        assertThat(savedAsset.getUploadedBy()).isEqualTo("user-1");
        assertThat(savedAsset.getObjectKey()).isEqualTo(opaqueKey);
        assertThat(savedAsset.getCreatedAt()).isEqualTo(FIXED_NOW);
        assertThat(savedAsset.getWidth()).isNull();
        assertThat(savedAsset.getHeight()).isNull();

        ArgumentCaptor<UploadSession> sessionCaptor = ArgumentCaptor.forClass(UploadSession.class);
        verify(uploadSessionRepository).save(sessionCaptor.capture());
        assertThat(sessionCaptor.getValue().getCreatedAt()).isEqualTo(FIXED_NOW);
        assertThat(sessionCaptor.getValue().getExpiresAt()).isEqualTo(FIXED_NOW.plusSeconds(300));

        ArgumentCaptor<StorageUsage> usageCaptor = ArgumentCaptor.forClass(StorageUsage.class);
        verify(storageUsageRepository).save(usageCaptor.capture());
        assertThat(usageCaptor.getValue().getReservedBytes()).isEqualTo(1024L);
        assertThat(usageCaptor.getValue().getUsedBytes()).isZero();

        ArgumentCaptor<MediaAuditLog> auditCaptor = ArgumentCaptor.forClass(MediaAuditLog.class);
        verify(mediaAuditLogRepository).save(auditCaptor.capture());
        assertThat(auditCaptor.getValue().getAction()).isEqualTo("UPLOAD_INTENT_CREATED");
        assertThat(auditCaptor.getValue().getCreatedAt()).isEqualTo(FIXED_NOW);
    }

    @Test
    void rejectsUnauthorizedMemberBeforeMetadataQuotaOrStorageWork() {
        doThrow(new GroupAccessDeniedException("User is not an active member"))
                .when(groupAuthorizationClient).verifyUploadPermission("group-1", "user-2");

        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1",
                "user-2",
                new CreateUploadIntentRequest("photo.png", "image/png", 512L, null)))
                .isInstanceOf(GroupAccessDeniedException.class);

        verify(storageUsageRepository, never()).ensureGroupRowExists(any());
        verify(mediaAssetRepository, never()).save(any());
        verify(uploadSessionRepository, never()).save(any());
        verify(minioStorageService, never()).generatePresignedPostUpload(any(), any(), anyLong(), anyLong(), any());
    }

    @Test
    void propagatesAuthorizationServiceFailureWithoutCreatingSession() {
        doThrow(new AuthorizationServiceException("Group Service unreachable"))
                .when(groupAuthorizationClient).verifyUploadPermission("group-1", "user-1");

        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1",
                "user-1",
                new CreateUploadIntentRequest("photo.png", "image/png", 512L, null)))
                .isInstanceOf(AuthorizationServiceException.class);

        verify(storageUsageRepository, never()).ensureGroupRowExists(any());
        verify(minioStorageService, never()).generatePresignedPostUpload(any(), any(), anyLong(), anyLong(), any());
    }

    @Test
    void rejectsMissingActorUserId() {
        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1",
                "   ",
                new CreateUploadIntentRequest("photo.png", "image/png", 512L, null)))
                .isInstanceOf(AuthenticationRequiredException.class);

        verify(groupAuthorizationClient, never()).verifyUploadPermission(any(), any());
    }

    @Test
    void rejectsInvalidMimeTypeControlCharsTraversalAndInvalidSizes() {
        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1", "user-1",
                new CreateUploadIntentRequest("photo.png", "application/pdf", 512L, null)))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_CONTENT_TYPE);

        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1", "user-1",
                new CreateUploadIntentRequest("photo.png", "image/jpeg", 512L, null)))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_CONTENT_TYPE);

        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1", "user-1",
                new CreateUploadIntentRequest("  ", "image/png", 512L, null)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1", "user-1",
                new CreateUploadIntentRequest("photo\r\ninject.png", "image/png", 512L, null)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1", "user-1",
                new CreateUploadIntentRequest("photo\ttab.png", "image/png", 512L, null)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1", "user-1",
                new CreateUploadIntentRequest("../evil.png", "image/png", 512L, null)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1", "user-1",
                new CreateUploadIntentRequest("photo.png", "image/png", 0L, null)))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.EMPTY_FILE);

        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1", "user-1",
                new CreateUploadIntentRequest("photo.png", "image/png", ImageValidationService.MAX_FILE_SIZE_BYTES + 1, null)))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FILE_TOO_LARGE);

        verify(minioStorageService, never()).generatePresignedPostUpload(any(), any(), anyLong(), anyLong(), any());
    }

    @Test
    void rejectsWhenGroupStorageQuotaWouldBeExceeded() {
        StorageUsage usage = new StorageUsage();
        usage.setGroupId("group-1");
        usage.setQuotaLimitBytes(10_000L);
        usage.setUsedBytes(6_000L);
        usage.setReservedBytes(3_500L);
        when(storageUsageRepository.findByGroupIdForUpdate("group-1")).thenReturn(Optional.of(usage));

        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1",
                "user-1",
                new CreateUploadIntentRequest("photo.jpg", "image/jpeg", 501L, null)))
                .isInstanceOf(StorageQuotaExceededException.class);

        verify(mediaAssetRepository, never()).save(any());
        verify(minioStorageService, never()).generatePresignedPostUpload(any(), any(), anyLong(), anyLong(), any());
    }

    @Test
    void enforcesGroupImageMbAndStorageMbLimitsWhenProvided() {
        when(groupAuthorizationClient.getResolvedMediaLimits("group-1"))
                .thenReturn(new GroupAuthorizationContract.GroupMediaLimits(2L * 1024L * 1024L, 1L * 1024L * 1024L));

        // Rejects file exceeding group's 2 MB imageMb rule
        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1",
                "user-1",
                new CreateUploadIntentRequest("photo.png", "image/png", 3L * 1024L * 1024L, null)))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FILE_TOO_LARGE);

        // Rejects upload exceeding group's 1 MB storageMb quota rule
        StorageUsage usage = new StorageUsage();
        usage.setGroupId("group-1");
        usage.setQuotaLimitBytes(StorageUsage.DEFAULT_QUOTA_LIMIT_BYTES);
        usage.setUsedBytes(900_000L);
        usage.setReservedBytes(0L);
        when(storageUsageRepository.findByGroupIdForUpdate("group-1")).thenReturn(Optional.of(usage));

        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1",
                "user-1",
                new CreateUploadIntentRequest("photo.png", "image/png", 200_000L, null)))
                .isInstanceOf(StorageQuotaExceededException.class);

        verify(mediaAssetRepository, never()).save(any());
        verify(minioStorageService, never()).generatePresignedPostUpload(any(), any(), anyLong(), anyLong(), any());
    }

    @Test
    void propagatesStorageExceptionWhenPresignedPostGenerationFails() throws Exception {
        String opaqueKey = "groups/group-1/originals/" + UUID.randomUUID();
        StorageUsage usage = new StorageUsage();
        usage.setGroupId("group-1");

        when(storageUsageRepository.findByGroupIdForUpdate("group-1")).thenReturn(Optional.of(usage));
        when(storageUsageRepository.save(any(StorageUsage.class))).thenAnswer(inv -> inv.getArgument(0));
        when(minioStorageService.generateOpaqueObjectKey("groups/group-1/originals")).thenReturn(opaqueKey);
        when(mediaAssetRepository.save(any(MediaAsset.class))).thenAnswer(inv -> {
            MediaAsset asset = inv.getArgument(0);
            setId(asset, UUID.randomUUID());
            return asset;
        });
        when(uploadSessionRepository.save(any(UploadSession.class))).thenAnswer(inv -> {
            UploadSession session = inv.getArgument(0);
            setId(session, UUID.randomUUID());
            return session;
        });
        when(minioStorageService.generatePresignedPostUpload(
                eq(opaqueKey), eq("image/png"), eq(1L), eq(ImageValidationService.MAX_FILE_SIZE_BYTES), eq(Duration.ofSeconds(300))))
                .thenThrow(new StorageException("MinIO unavailable"));

        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                "group-1",
                "user-1",
                new CreateUploadIntentRequest("photo.png", "image/png", 2048L, null)))
                .isInstanceOf(StorageException.class);
    }

    private void setId(Object entity, UUID id) throws Exception {
        Field idField = entity.getClass().getDeclaredField("id");
        idField.setAccessible(true);
        idField.set(entity, id);
    }
}
