package com.circleup.media_service.service;

import com.circleup.media_service.dto.CompleteUploadResponse;
import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.OutboxEvent;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.StorageUsage;
import com.circleup.media_service.entity.UploadSession;
import com.circleup.media_service.entity.UploadSessionStatus;
import com.circleup.media_service.exception.UploadSessionExpiredException;
import com.circleup.media_service.exception.UploadVerificationException;
import com.circleup.media_service.exception.UploadedObjectNotFoundException;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

@SpringBootTest
class UploadCompletionPersistenceIntegrationTest {

    @Autowired
    private UploadSessionService uploadSessionService;

    @Autowired
    private UploadSessionCleanupStateService uploadSessionCleanupStateService;

    @Autowired
    private UploadCompletionService uploadCompletionService;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private UploadSessionRepository uploadSessionRepository;

    @Autowired
    private StorageUsageRepository storageUsageRepository;

    @Autowired
    private MediaAuditLogRepository mediaAuditLogRepository;

    @MockitoSpyBean
    private OutboxEventRepository outboxEventRepository;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

    @MockitoBean
    private MinioStorageService minioStorageService;

    private String testGroupId;

    @AfterEach
    void cleanupTestRecords() {
        if (testGroupId == null) {
            return;
        }
        List<MediaAuditLog> logs = mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(testGroupId);
        mediaAuditLogRepository.deleteAll(logs);

        List<MediaAsset> allAssets = new ArrayList<>();
        for (MediaStatus status : MediaStatus.values()) {
            allAssets.addAll(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(testGroupId, status));
        }
        for (MediaAsset asset : allAssets) {
            outboxEventRepository.deleteAll(
                    outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("MEDIA_ASSET", asset.getId()));
            uploadSessionRepository.deleteAll(
                    uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(asset.getId()));
        }
        mediaAssetRepository.deleteAll(allAssets);
        storageUsageRepository.findByGroupId(testGroupId).ifPresent(storageUsageRepository::delete);
    }

    @Test
    void completesUploadReconcilesQuotaPersistsOutboxAndHandlesIdempotentRetriesInPostgres() {
        testGroupId = "it-comp-" + UUID.randomUUID();
        UploadIntentResponse intent = createIntent(testGroupId, "actor-comp-1", "photo.png", "image/png", 4096L);
        String key = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow().getObjectKey();

        when(minioStorageService.statObject(key))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(4096L, "image/png", "\"etag\"", null));

        CompleteUploadResponse first = uploadCompletionService.completeUpload(intent.mediaAssetId(), "actor-comp-1", null);
        CompleteUploadResponse repeat = uploadCompletionService.completeUpload(intent.mediaAssetId(), "actor-comp-1", null);

        assertThat(first.mediaStatus()).isEqualTo(MediaStatus.UPLOADED);
        assertThat(first.uploadSessionStatus()).isEqualTo(UploadSessionStatus.COMPLETED);
        assertThat(repeat.mediaStatus()).isEqualTo(MediaStatus.UPLOADED);

        MediaAsset asset = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
        assertThat(asset.getStatus()).isEqualTo(MediaStatus.UPLOADED);
        assertThat(asset.getScanStatus()).isEqualTo(ScanStatus.PENDING);

        UploadSession session = uploadSessionRepository.findById(intent.uploadSessionId()).orElseThrow();
        assertThat(session.getStatus()).isEqualTo(UploadSessionStatus.COMPLETED);
        assertThat(session.getReservedBytes()).isZero();
        assertThat(session.getCompletedAt()).isNotNull();

        StorageUsage usage = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
        assertThat(usage.getReservedBytes()).isZero();
        assertThat(usage.getUsedBytes()).isEqualTo(4096L);
        assertThat(usage.getAssetCount()).isEqualTo(1);

        List<OutboxEvent> outboxEvents = outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("MEDIA_ASSET", asset.getId());
        assertThat(outboxEvents).hasSize(1);
        assertThat(outboxEvents.getFirst().getEventType()).isEqualTo("MEDIA_UPLOAD_COMPLETED");
        assertThat(outboxEvents.getFirst().getPublishedAt()).isNull();
        assertThat(outboxEvents.getFirst().getPayload()).doesNotContain(key);
    }

    @Test
    void doesNotConsumeOrReleaseQuotaWhenObjectVerificationOrExpiryFails() {
        testGroupId = "it-comp-fail-" + UUID.randomUUID();
        UploadIntentResponse intent = createIntent(testGroupId, "actor-comp-2", "photo.jpg", "image/jpeg", 2048L);
        String key = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow().getObjectKey();

        when(minioStorageService.statObject(key))
                .thenThrow(new UploadedObjectNotFoundException("Not uploaded"))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(1024L, "image/jpeg", "\"e\"", null));

        assertThatThrownBy(() -> uploadCompletionService.completeUpload(intent.mediaAssetId(), "actor-comp-2", null))
                .isInstanceOf(UploadedObjectNotFoundException.class);
        assertThatThrownBy(() -> uploadCompletionService.completeUpload(intent.mediaAssetId(), "actor-comp-2", null))
                .isInstanceOf(UploadVerificationException.class);

        UploadSession session = uploadSessionRepository.findById(intent.uploadSessionId()).orElseThrow();
        session.setExpiresAt(Instant.now().minusSeconds(5));
        uploadSessionRepository.save(session);

        assertThatThrownBy(() -> uploadCompletionService.completeUpload(intent.mediaAssetId(), "actor-comp-2", null))
                .isInstanceOf(UploadSessionExpiredException.class);

        MediaAsset asset = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
        assertThat(asset.getStatus()).isEqualTo(MediaStatus.PENDING_UPLOAD);

        StorageUsage usage = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
        assertThat(usage.getReservedBytes()).isEqualTo(2048L);
        assertThat(usage.getUsedBytes()).isZero();
        assertThat(usage.getAssetCount()).isZero();
        assertThat(outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                "MEDIA_ASSET", asset.getId())).isEmpty();
    }

    @Test
    void rollsBackQuotaAssetSessionAndAuditLogWhenOutboxSaveFails() {
        testGroupId = "it-comp-rb-" + UUID.randomUUID();
        UploadIntentResponse intent = createIntent(testGroupId, "actor-comp-3", "photo.png", "image/png", 3072L);
        String key = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow().getObjectKey();

        when(minioStorageService.statObject(key))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(3072L, "image/png", "\"e\"", null));
        doThrow(new DataAccessResourceFailureException("Simulated outbox write failure"))
                .when(outboxEventRepository).save(any(OutboxEvent.class));

        assertThatThrownBy(() -> uploadCompletionService.completeUpload(intent.mediaAssetId(), "actor-comp-3", null))
                .isInstanceOf(DataAccessResourceFailureException.class);

        MediaAsset asset = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
        assertThat(asset.getStatus()).isEqualTo(MediaStatus.PENDING_UPLOAD);

        UploadSession session = uploadSessionRepository.findById(intent.uploadSessionId()).orElseThrow();
        assertThat(session.getStatus()).isEqualTo(UploadSessionStatus.INITIATED);
        assertThat(session.getReservedBytes()).isEqualTo(3072L);

        StorageUsage usage = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
        assertThat(usage.getReservedBytes()).isEqualTo(3072L);
        assertThat(usage.getUsedBytes()).isZero();
        assertThat(usage.getAssetCount()).isZero();
    }

    @Test
    void preventsDuplicateOutboxAndQuotaAccountingUnderConcurrentCompletionRetries() throws Exception {
        testGroupId = "it-comp-conc-" + UUID.randomUUID();
        UploadIntentResponse intent = createIntent(testGroupId, "actor-comp-4", "photo.png", "image/png", 4096L);
        String key = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow().getObjectKey();

        when(minioStorageService.statObject(key))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(4096L, "image/png", "\"e\"", null));

        int threads = 4;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<CompleteUploadResponse>> futures = new ArrayList<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return uploadCompletionService.completeUpload(intent.mediaAssetId(), "actor-comp-4", null);
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<CompleteUploadResponse> future : futures) {
                CompleteUploadResponse resp = future.get(15, TimeUnit.SECONDS);
                assertThat(resp.mediaStatus()).isEqualTo(MediaStatus.UPLOADED);
            }
        }

        StorageUsage usage = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
        assertThat(usage.getReservedBytes()).isZero();
        assertThat(usage.getUsedBytes()).isEqualTo(4096L);
        assertThat(usage.getAssetCount()).isEqualTo(1);
        assertThat(outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                "MEDIA_ASSET", intent.mediaAssetId())).hasSize(1);
    }

    @Test
    void completesUploadingSessionAfterRetryableFailureWithIdempotentQuotaAndOutboxInPostgres() {
        testGroupId = "it-comp-retry-" + UUID.randomUUID();
        UploadIntentResponse intent = createIntent(testGroupId, "actor-comp-5", "retry-photo.png", "image/png", 4096L);
        String key = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow().getObjectKey();

        UploadSessionCleanupStateService.FailureOutcome failure =
                uploadSessionCleanupStateService.recordSessionFailure(
                        intent.uploadSessionId(),
                        false,
                        "Transient client upload timeout"
                );
        assertThat(failure.released()).isFalse();
        assertThat(failure.bytes()).isEqualTo(4096L);

        UploadSession uploadingSession = uploadSessionRepository.findById(intent.uploadSessionId()).orElseThrow();
        assertThat(uploadingSession.getStatus()).isEqualTo(UploadSessionStatus.UPLOADING);
        assertThat(uploadingSession.getAttemptCount()).isEqualTo(1);

        when(minioStorageService.statObject(key))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(4096L, "image/png", "\"etag\"", null));

        CompleteUploadResponse first = uploadCompletionService.completeUpload(
                intent.mediaAssetId(), "actor-comp-5", null);
        CompleteUploadResponse repeat = uploadCompletionService.completeUpload(
                intent.mediaAssetId(), "actor-comp-5", null);

        assertThat(first.mediaStatus()).isEqualTo(MediaStatus.UPLOADED);
        assertThat(first.uploadSessionStatus()).isEqualTo(UploadSessionStatus.COMPLETED);
        assertThat(repeat.mediaStatus()).isEqualTo(MediaStatus.UPLOADED);
        assertThat(repeat.uploadSessionStatus()).isEqualTo(UploadSessionStatus.COMPLETED);

        MediaAsset asset = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
        assertThat(asset.getStatus()).isEqualTo(MediaStatus.UPLOADED);

        UploadSession completedSession = uploadSessionRepository.findById(intent.uploadSessionId()).orElseThrow();
        assertThat(completedSession.getStatus()).isEqualTo(UploadSessionStatus.COMPLETED);
        assertThat(completedSession.getReservedBytes()).isZero();

        StorageUsage usage = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
        assertThat(usage.getReservedBytes()).isZero();
        assertThat(usage.getUsedBytes()).isEqualTo(4096L);
        assertThat(usage.getAssetCount()).isEqualTo(1);

        List<OutboxEvent> outboxEvents = outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("MEDIA_ASSET", asset.getId());
        assertThat(outboxEvents).hasSize(1);
        assertThat(outboxEvents.getFirst().getEventType()).isEqualTo("MEDIA_UPLOAD_COMPLETED");
    }

    private UploadIntentResponse createIntent(
            String groupId, String actor, String filename, String mime, long sizeBytes
    ) {
        String key = "groups/" + groupId + "/originals/" + UUID.randomUUID();
        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, actor);
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/originals")).thenReturn(key);
        when(minioStorageService.generatePresignedPostUpload(
                eq(key), eq(mime), eq(1L), eq(ImageValidationService.MAX_FILE_SIZE_BYTES), any(Duration.class)))
                .thenReturn(new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media",
                        Map.of("key", key, "Content-Type", mime, "policy", "p", "x-amz-signature", "s")
                ));
        return uploadSessionService.createUploadIntent(
                groupId, actor, new CreateUploadIntentRequest(filename, mime, sizeBytes, null));
    }
}
