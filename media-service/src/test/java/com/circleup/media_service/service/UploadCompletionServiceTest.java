package com.circleup.media_service.service;

import com.circleup.media_service.dto.CompleteUploadRequest;
import com.circleup.media_service.dto.CompleteUploadResponse;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.OutboxEvent;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.StorageUsage;
import com.circleup.media_service.entity.UploadSession;
import com.circleup.media_service.entity.UploadSessionStatus;
import com.circleup.media_service.exception.AuthenticationRequiredException;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.InvalidImageException;
import com.circleup.media_service.exception.InvalidImageException.ErrorCode;
import com.circleup.media_service.exception.InvalidUploadStateException;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.exception.UploadSessionExpiredException;
import com.circleup.media_service.exception.UploadVerificationException;
import com.circleup.media_service.exception.UploadedObjectNotFoundException;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UploadCompletionServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-24T09:00:00Z");

    @Mock
    private MediaAssetRepository mediaAssetRepository;
    @Mock
    private UploadSessionRepository uploadSessionRepository;
    @Mock
    private StorageUsageRepository storageUsageRepository;
    @Mock
    private MediaAuditLogRepository mediaAuditLogRepository;
    @Mock
    private OutboxEventRepository outboxEventRepository;
    @Mock
    private MinioStorageService minioStorageService;
    @Mock
    private GroupAuthorizationClient groupAuthorizationClient;

    private UploadCompletionService completionService;

    @BeforeEach
    void setUp() {
        completionService = new UploadCompletionService(
                mediaAssetRepository,
                uploadSessionRepository,
                storageUsageRepository,
                mediaAuditLogRepository,
                outboxEventRepository,
                minioStorageService,
                groupAuthorizationClient,
                new ObjectMapper(),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void completesUploadVerifiesMinioMetadataReconcilesQuotaAndCreatesOutboxEvent() throws Exception {
        UUID mediaId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        String objectKey = "groups/group-1/originals/" + mediaId;

        MediaAsset asset = buildAsset(mediaId, "group-1", "actor-1", objectKey, "image/png", 4096L, MediaStatus.PENDING_UPLOAD);
        UploadSession session = buildSession(sessionId, asset, "group-1", "actor-1", objectKey, "image/png", 4096L,
                UploadSessionStatus.INITIATED, NOW.plusSeconds(120));
        StorageUsage usage = buildUsage("group-1", 1_000_000L, 1000L, 4096L, 1);

        when(mediaAssetRepository.findByIdForUpdate(mediaId)).thenReturn(Optional.of(asset));
        when(uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(mediaId)).thenReturn(List.of(session));
        when(minioStorageService.statObject(objectKey)).thenReturn(
                new MinioStorageService.StoredObjectMetadata(4096L, "image/png", "\"etag\"", "a".repeat(64)));
        when(storageUsageRepository.findByGroupIdForUpdate("group-1")).thenReturn(Optional.of(usage));
        when(mediaAssetRepository.save(any(MediaAsset.class))).thenAnswer(inv -> inv.getArgument(0));
        when(uploadSessionRepository.save(any(UploadSession.class))).thenAnswer(inv -> inv.getArgument(0));
        when(outboxEventRepository.existsByAggregateTypeAndAggregateIdAndEventType(
                "MEDIA_ASSET", mediaId, "MEDIA_UPLOAD_COMPLETED")).thenReturn(false);

        CompleteUploadResponse response = completionService.completeUpload(
                mediaId, "actor-1", new CompleteUploadRequest(sessionId));

        verify(groupAuthorizationClient).verifyUploadPermission("group-1", "actor-1");
        assertThat(response.mediaAssetId()).isEqualTo(mediaId);
        assertThat(response.uploadSessionId()).isEqualTo(sessionId);
        assertThat(response.mediaStatus()).isEqualTo(MediaStatus.UPLOADED);
        assertThat(response.scanStatus()).isEqualTo(ScanStatus.PENDING);
        assertThat(response.uploadSessionStatus()).isEqualTo(UploadSessionStatus.COMPLETED);
        assertThat(response.sizeBytes()).isEqualTo(4096L);
        assertThat(response.contentType()).isEqualTo("image/png");
        assertThat(response.checksumSha256()).isEqualTo("a".repeat(64));
        assertThat(response.completedAt()).isEqualTo(NOW);

        assertThat(usage.getReservedBytes()).isZero();
        assertThat(usage.getUsedBytes()).isEqualTo(5096L);
        assertThat(usage.getAssetCount()).isEqualTo(2);
        assertThat(session.getReservedBytes()).isZero();

        ArgumentCaptor<MediaAuditLog> auditCaptor = ArgumentCaptor.forClass(MediaAuditLog.class);
        verify(mediaAuditLogRepository).save(auditCaptor.capture());
        assertThat(auditCaptor.getValue().getAction()).isEqualTo("UPLOAD_COMPLETED");
        assertThat(auditCaptor.getValue().getTargetId()).isEqualTo(mediaId);

        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(outboxCaptor.capture());
        OutboxEvent event = outboxCaptor.getValue();
        assertThat(event.getEventType()).isEqualTo("MEDIA_UPLOAD_COMPLETED");
        assertThat(event.getAggregateType()).isEqualTo("MEDIA_ASSET");
        assertThat(event.getAggregateId()).isEqualTo(mediaId);
        assertThat(event.getPayload()).contains("\"status\":\"UPLOADED\"").doesNotContain(objectKey);
    }

    @Test
    void returnsIdempotentResponseOnRepeatedCompletionWithoutDuplicateAccountingOrOutbox() throws Exception {
        UUID mediaId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        String objectKey = "groups/group-1/originals/" + mediaId;

        MediaAsset asset = buildAsset(mediaId, "group-1", "actor-1", objectKey, "image/png", 4096L, MediaStatus.UPLOADED);
        asset.setUpdatedAt(NOW.minusSeconds(10));
        UploadSession session = buildSession(sessionId, asset, "group-1", "actor-1", objectKey, "image/png", 4096L,
                UploadSessionStatus.COMPLETED, NOW.plusSeconds(120));
        session.setReservedBytes(0L);
        session.setCompletedAt(NOW.minusSeconds(10));

        when(mediaAssetRepository.findByIdForUpdate(mediaId)).thenReturn(Optional.of(asset));
        when(uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(mediaId)).thenReturn(List.of(session));

        CompleteUploadResponse response = completionService.completeUpload(mediaId, "actor-1", null);

        assertThat(response.mediaStatus()).isEqualTo(MediaStatus.UPLOADED);
        assertThat(response.uploadSessionStatus()).isEqualTo(UploadSessionStatus.COMPLETED);
        verifyNoInteractions(minioStorageService, storageUsageRepository, mediaAuditLogRepository, outboxEventRepository);
    }

    @Test
    void rejectsMissingMediaSessionOrWrongOwnerBeforeMinioCheck() throws Exception {
        UUID missingId = UUID.randomUUID();
        when(mediaAssetRepository.findByIdForUpdate(missingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> completionService.completeUpload(missingId, "actor-1", null))
                .isInstanceOf(ResourceNotFoundException.class);

        UUID mediaId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        MediaAsset asset = buildAsset(mediaId, "group-1", "owner-1", "groups/group-1/originals/x",
                "image/png", 4096L, MediaStatus.PENDING_UPLOAD);
        UploadSession session = buildSession(sessionId, asset, "group-1", "owner-1", "groups/group-1/originals/x",
                "image/png", 4096L, UploadSessionStatus.INITIATED, NOW.plusSeconds(120));

        when(mediaAssetRepository.findByIdForUpdate(mediaId)).thenReturn(Optional.of(asset));
        when(uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(mediaId)).thenReturn(List.of(session));

        assertThatThrownBy(() -> completionService.completeUpload(mediaId, "other-user", null))
                .isInstanceOf(GroupAccessDeniedException.class);

        verifyNoInteractions(minioStorageService, storageUsageRepository, outboxEventRepository);
    }

    @Test
    void rejectsExpiredSessionAndInvalidLifecycleStateWithoutModifyingQuota() throws Exception {
        UUID mediaId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        MediaAsset asset = buildAsset(mediaId, "group-1", "actor-1", "groups/group-1/originals/x",
                "image/png", 4096L, MediaStatus.PENDING_UPLOAD);
        UploadSession expiredSession = buildSession(sessionId, asset, "group-1", "actor-1", "groups/group-1/originals/x",
                "image/png", 4096L, UploadSessionStatus.INITIATED, NOW.minusSeconds(1));

        when(mediaAssetRepository.findByIdForUpdate(mediaId)).thenReturn(Optional.of(asset));
        when(uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(mediaId)).thenReturn(List.of(expiredSession));

        assertThatThrownBy(() -> completionService.completeUpload(mediaId, "actor-1", null))
                .isInstanceOf(UploadSessionExpiredException.class);

        asset.setStatus(MediaStatus.READY);
        assertThatThrownBy(() -> completionService.completeUpload(mediaId, "actor-1", null))
                .isInstanceOf(InvalidUploadStateException.class);

        asset.setStatus(MediaStatus.PENDING_UPLOAD);
        UploadSession uploadingExpiredSession = buildSession(sessionId, asset, "group-1", "actor-1",
                "groups/group-1/originals/x", "image/png", 4096L, UploadSessionStatus.UPLOADING, NOW.minusSeconds(1));
        when(uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(mediaId))
                .thenReturn(List.of(uploadingExpiredSession));
        assertThatThrownBy(() -> completionService.completeUpload(mediaId, "actor-1", null))
                .isInstanceOf(UploadSessionExpiredException.class);

        UploadSession failedSession = buildSession(sessionId, asset, "group-1", "actor-1",
                "groups/group-1/originals/x", "image/png", 4096L, UploadSessionStatus.FAILED, NOW.plusSeconds(120));
        when(uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(mediaId))
                .thenReturn(List.of(failedSession));
        assertThatThrownBy(() -> completionService.completeUpload(mediaId, "actor-1", null))
                .isInstanceOf(InvalidUploadStateException.class);

        verifyNoInteractions(minioStorageService, storageUsageRepository, outboxEventRepository);
    }

    @Test
    void completesUploadingSessionAfterRetryableFailureAndPreservesIdempotency() throws Exception {
        UUID mediaId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        String objectKey = "groups/group-1/originals/" + mediaId;

        MediaAsset asset = buildAsset(mediaId, "group-1", "actor-1", objectKey, "image/png", 4096L, MediaStatus.PENDING_UPLOAD);
        UploadSession session = buildSession(sessionId, asset, "group-1", "actor-1", objectKey, "image/png", 4096L,
                UploadSessionStatus.UPLOADING, NOW.plusSeconds(120));
        session.setAttemptCount(1);
        StorageUsage usage = buildUsage("group-1", 1_000_000L, 1000L, 4096L, 1);

        when(mediaAssetRepository.findByIdForUpdate(mediaId)).thenReturn(Optional.of(asset));
        when(uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(mediaId)).thenReturn(List.of(session));
        when(minioStorageService.statObject(objectKey)).thenReturn(
                new MinioStorageService.StoredObjectMetadata(4096L, "image/png", "\"etag\"", null));
        when(storageUsageRepository.findByGroupIdForUpdate("group-1")).thenReturn(Optional.of(usage));
        when(mediaAssetRepository.save(any(MediaAsset.class))).thenAnswer(inv -> inv.getArgument(0));
        when(uploadSessionRepository.save(any(UploadSession.class))).thenAnswer(inv -> inv.getArgument(0));
        when(outboxEventRepository.existsByAggregateTypeAndAggregateIdAndEventType(
                "MEDIA_ASSET", mediaId, "MEDIA_UPLOAD_COMPLETED")).thenReturn(false);

        CompleteUploadResponse first = completionService.completeUpload(
                mediaId, "actor-1", new CompleteUploadRequest(sessionId));

        assertThat(first.mediaStatus()).isEqualTo(MediaStatus.UPLOADED);
        assertThat(first.uploadSessionStatus()).isEqualTo(UploadSessionStatus.COMPLETED);
        assertThat(usage.getReservedBytes()).isZero();
        assertThat(usage.getUsedBytes()).isEqualTo(5096L);
        assertThat(usage.getAssetCount()).isEqualTo(2);
        assertThat(session.getReservedBytes()).isZero();
        verify(outboxEventRepository).save(any(OutboxEvent.class));

        CompleteUploadResponse repeat = completionService.completeUpload(
                mediaId, "actor-1", new CompleteUploadRequest(sessionId));
        assertThat(repeat.mediaStatus()).isEqualTo(MediaStatus.UPLOADED);
        assertThat(repeat.uploadSessionStatus()).isEqualTo(UploadSessionStatus.COMPLETED);
        verify(storageUsageRepository).findByGroupIdForUpdate("group-1");
        verify(outboxEventRepository).save(any(OutboxEvent.class));
    }

    @Test
    void rejectsMissingObjectWrongSizeOversizedOrWrongMimeWithoutModifyingQuota() throws Exception {
        UUID mediaId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        String key = "groups/group-1/originals/" + mediaId;
        MediaAsset asset = buildAsset(mediaId, "group-1", "actor-1", key, "image/png", 4096L, MediaStatus.PENDING_UPLOAD);
        UploadSession session = buildSession(sessionId, asset, "group-1", "actor-1", key, "image/png", 4096L,
                UploadSessionStatus.INITIATED, NOW.plusSeconds(120));

        when(mediaAssetRepository.findByIdForUpdate(mediaId)).thenReturn(Optional.of(asset));
        when(uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(mediaId)).thenReturn(List.of(session));

        when(minioStorageService.statObject(key))
                .thenThrow(new UploadedObjectNotFoundException("missing"))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(2048L, "image/png", "e", null))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(ImageValidationService.MAX_FILE_SIZE_BYTES + 1, "image/png", "e", null))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(4096L, "image/jpeg", "e", null))
                .thenThrow(new StorageException("MinIO down"));

        assertThatThrownBy(() -> completionService.completeUpload(mediaId, "actor-1", null))
                .isInstanceOf(UploadedObjectNotFoundException.class);
        assertThatThrownBy(() -> completionService.completeUpload(mediaId, "actor-1", null))
                .isInstanceOf(UploadVerificationException.class);
        assertThatThrownBy(() -> completionService.completeUpload(mediaId, "actor-1", null))
                .isInstanceOf(InvalidImageException.class)
                .extracting(ex -> ((InvalidImageException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FILE_TOO_LARGE);
        assertThatThrownBy(() -> completionService.completeUpload(mediaId, "actor-1", null))
                .isInstanceOf(UploadVerificationException.class);
        assertThatThrownBy(() -> completionService.completeUpload(mediaId, "actor-1", null))
                .isInstanceOf(StorageException.class);

        verifyNoInteractions(storageUsageRepository, mediaAuditLogRepository, outboxEventRepository);
        verify(mediaAssetRepository, never()).save(any());
    }

    @Test
    void skipsDuplicateOutboxEventIfAlreadyRecorded() throws Exception {
        UUID mediaId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        String key = "groups/group-1/originals/" + mediaId;
        MediaAsset asset = buildAsset(mediaId, "group-1", "actor-1", key, "image/jpeg", 2048L, MediaStatus.PENDING_UPLOAD);
        UploadSession session = buildSession(sessionId, asset, "group-1", "actor-1", key, "image/jpeg", 2048L,
                UploadSessionStatus.INITIATED, NOW.plusSeconds(120));
        StorageUsage usage = buildUsage("group-1", 100_000L, 0L, 2048L, 0);

        when(mediaAssetRepository.findByIdForUpdate(mediaId)).thenReturn(Optional.of(asset));
        when(uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(mediaId)).thenReturn(List.of(session));
        when(minioStorageService.statObject(key)).thenReturn(
                new MinioStorageService.StoredObjectMetadata(2048L, "image/jpeg", "e", null));
        when(storageUsageRepository.findByGroupIdForUpdate("group-1")).thenReturn(Optional.of(usage));
        when(mediaAssetRepository.save(any(MediaAsset.class))).thenAnswer(inv -> inv.getArgument(0));
        when(uploadSessionRepository.save(any(UploadSession.class))).thenAnswer(inv -> inv.getArgument(0));
        when(outboxEventRepository.existsByAggregateTypeAndAggregateIdAndEventType(
                "MEDIA_ASSET", mediaId, "MEDIA_UPLOAD_COMPLETED")).thenReturn(true);

        completionService.completeUpload(mediaId, "actor-1", null);

        verify(outboxEventRepository, never()).save(any());
    }

    @Test
    void rejectsRemovedGroupOwnerAndAuthorizationOutageBeforeMinioOrQuotaChanges() throws Exception {
        UUID mediaId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        String key = "groups/group-1/originals/" + mediaId;
        MediaAsset asset = buildAsset(mediaId, "group-1", "actor-1", key, "image/png", 4096L, MediaStatus.PENDING_UPLOAD);
        UploadSession session = buildSession(sessionId, asset, "group-1", "actor-1", key, "image/png", 4096L,
                UploadSessionStatus.INITIATED, NOW.plusSeconds(120));

        when(mediaAssetRepository.findByIdForUpdate(mediaId)).thenReturn(Optional.of(asset));
        when(uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(mediaId)).thenReturn(List.of(session));

        doThrow(new GroupAccessDeniedException("Removed from group"))
                .when(groupAuthorizationClient).verifyUploadPermission("group-1", "actor-1");
        assertThatThrownBy(() -> completionService.completeUpload(mediaId, "actor-1", null))
                .isInstanceOf(GroupAccessDeniedException.class);

        doThrow(new AuthorizationServiceException("Group Service down"))
                .when(groupAuthorizationClient).verifyUploadPermission("group-1", "actor-1");
        assertThatThrownBy(() -> completionService.completeUpload(mediaId, "actor-1", null))
                .isInstanceOf(AuthorizationServiceException.class);

        verifyNoInteractions(minioStorageService, storageUsageRepository, outboxEventRepository);
    }

    @Test
    void validatesActorUserIdBoundsBeforeDatabaseLookupAndAcceptsHundredCharacters() throws Exception {
        UUID mediaId = UUID.randomUUID();
        assertThatThrownBy(() -> completionService.completeUpload(mediaId, null, null))
                .isInstanceOf(AuthenticationRequiredException.class);
        assertThatThrownBy(() -> completionService.completeUpload(mediaId, "   ", null))
                .isInstanceOf(AuthenticationRequiredException.class);
        assertThatThrownBy(() -> completionService.completeUpload(mediaId, "u".repeat(101), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("100");
        verifyNoInteractions(mediaAssetRepository, groupAuthorizationClient, minioStorageService);

        String actor100 = "u".repeat(100);
        UUID sessionId = UUID.randomUUID();
        String key = "groups/group-1/originals/" + mediaId;
        MediaAsset asset = buildAsset(mediaId, "group-1", actor100, key, "image/png", 4096L, MediaStatus.PENDING_UPLOAD);
        UploadSession session = buildSession(sessionId, asset, "group-1", actor100, key, "image/png", 4096L,
                UploadSessionStatus.INITIATED, NOW.plusSeconds(120));
        StorageUsage usage = buildUsage("group-1", 1_000_000L, 0L, 4096L, 0);

        when(mediaAssetRepository.findByIdForUpdate(mediaId)).thenReturn(Optional.of(asset));
        when(uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(mediaId)).thenReturn(List.of(session));
        when(minioStorageService.statObject(key))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(4096L, "image/png", "\"etag\"", null));
        when(storageUsageRepository.findByGroupIdForUpdate("group-1")).thenReturn(Optional.of(usage));
        when(mediaAssetRepository.save(any(MediaAsset.class))).thenAnswer(inv -> inv.getArgument(0));
        when(uploadSessionRepository.save(any(UploadSession.class))).thenAnswer(inv -> inv.getArgument(0));

        CompleteUploadResponse response = completionService.completeUpload(mediaId, " " + actor100 + " ", null);
        assertThat(response.mediaStatus()).isEqualTo(MediaStatus.UPLOADED);
        verify(groupAuthorizationClient).verifyUploadPermission("group-1", actor100);
    }

    private MediaAsset buildAsset(
            UUID id, String groupId, String uploadedBy, String key, String mime, long size, MediaStatus status
    ) throws Exception {
        MediaAsset asset = new MediaAsset();
        setField(asset, "id", id);
        asset.setGroupId(groupId);
        asset.setUploadedBy(uploadedBy);
        asset.setObjectKey(key);
        asset.setBucketName("circleup-media");
        asset.setOriginalFilename("photo.png");
        asset.setContentType(mime);
        asset.setSizeBytes(size);
        asset.setStatus(status);
        asset.setScanStatus(ScanStatus.PENDING);
        asset.setCreatedAt(NOW.minusSeconds(60));
        asset.setUpdatedAt(NOW.minusSeconds(60));
        return asset;
    }

    private UploadSession buildSession(
            UUID id, MediaAsset asset, String groupId, String userId, String key, String mime, long size,
            UploadSessionStatus status, Instant expiresAt
    ) throws Exception {
        UploadSession session = new UploadSession();
        setField(session, "id", id);
        session.setMediaAsset(asset);
        session.setGroupId(groupId);
        session.setUserId(userId);
        session.setObjectKey(key);
        session.setExpectedContentType(mime);
        session.setExpectedSizeBytes(size);
        session.setReservedBytes(size);
        session.setStatus(status);
        session.setExpiresAt(expiresAt);
        session.setCreatedAt(NOW.minusSeconds(60));
        session.setUpdatedAt(NOW.minusSeconds(60));
        return session;
    }

    private StorageUsage buildUsage(String groupId, long limit, long used, long reserved, int assetCount) {
        StorageUsage usage = new StorageUsage();
        usage.setGroupId(groupId);
        usage.setQuotaLimitBytes(limit);
        usage.setUsedBytes(used);
        usage.setReservedBytes(reserved);
        usage.setAssetCount(assetCount);
        return usage;
    }

    private void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }
}
