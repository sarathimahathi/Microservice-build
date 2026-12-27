package com.circleup.media_service.service;

import com.circleup.media_service.dto.CompleteUploadResponse;
import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.StorageUsageResponse;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.StorageUsage;
import com.circleup.media_service.entity.UploadSession;
import com.circleup.media_service.entity.UploadSessionStatus;
import com.circleup.media_service.exception.InvalidUploadStateException;
import com.circleup.media_service.exception.StorageQuotaExceededException;
import com.circleup.media_service.exception.UploadSessionExpiredException;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import com.circleup.media_service.service.UploadSessionCleanupService.CleanupBatchSummary;
import com.circleup.media_service.service.UploadSessionCleanupStateService.FailureOutcome;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
    "media.processing.scheduler-enabled=false",
    "media.upload.cleanup-enabled=false"
})
class StorageQuotaPersistenceIntegrationTest {

    @Autowired
    private StorageQuotaService storageQuotaService;

    @Autowired
    private UploadSessionService uploadSessionService;

    @Autowired
    private UploadCompletionService uploadCompletionService;

    @Autowired
    private UploadSessionCleanupService cleanupService;

    @Autowired
    private UploadSessionCleanupStateService cleanupStateService;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private UploadSessionRepository uploadSessionRepository;

    @Autowired
    private StorageUsageRepository storageUsageRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @MockitoSpyBean
    private MediaAuditLogRepository mediaAuditLogRepository;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

    @MockitoBean
    private MinioStorageService minioStorageService;

    private final List<String> groupsToCleanup = new ArrayList<>();

    @AfterEach
    void cleanupTestRecords() {
        Mockito.reset(mediaAuditLogRepository);
        for (String groupId : groupsToCleanup) {
            mediaAuditLogRepository.deleteAll(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(groupId));

            List<MediaAsset> allAssets = new ArrayList<>();
            for (MediaStatus status : MediaStatus.values()) {
                allAssets.addAll(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(groupId, status));
            }
            for (MediaAsset asset : allAssets) {
                outboxEventRepository.deleteAll(
                        outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("MEDIA_ASSET", asset.getId()));
                uploadSessionRepository.deleteAll(
                        uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(asset.getId()));
            }
            mediaAssetRepository.deleteAll(allAssets);
            storageUsageRepository.findByGroupId(groupId).ifPresent(storageUsageRepository::delete);
        }
        groupsToCleanup.clear();
    }

    @Test
    void handlesReadDefaultsBoundaryReservationsConcurrentReservationsReconciliationAndDuplicateCompletion() throws Exception {
        String groupId = newTestGroup("it-quota-conc");
        doNothing().when(groupAuthorizationClient).verifyReadPermission(groupId, "member-1");
        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, "member-1");
        mockMinioUpload(groupId);

        // No StorageUsage row yet: GET returns defaults without creating a row.
        StorageUsageResponse emptyUsage = storageQuotaService.getGroupStorageUsage(groupId, "member-1");
        assertThat(emptyUsage.quotaLimitBytes()).isEqualTo(StorageUsage.DEFAULT_QUOTA_LIMIT_BYTES);
        assertThat(emptyUsage.availableBytes()).isEqualTo(StorageUsage.DEFAULT_QUOTA_LIMIT_BYTES);
        assertThat(storageUsageRepository.findByGroupId(groupId)).isEmpty();

        // Provision tight quota: 20,000 bytes (room for exactly two 10,000-byte uploads).
        StorageUsage quotaRow = new StorageUsage();
        quotaRow.setGroupId(groupId);
        quotaRow.setQuotaLimitBytes(20_000L);
        quotaRow.setUsedBytes(0L);
        quotaRow.setReservedBytes(0L);
        quotaRow.setAssetCount(0);
        storageUsageRepository.saveAndFlush(quotaRow);

        // Concurrent 4x 10,000-byte reservations -> exactly 2 succeed, 2 get StorageQuotaExceededException.
        int threads = 4;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<UploadIntentResponse>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    go.await(5, TimeUnit.SECONDS);
                    return uploadSessionService.createUploadIntent(
                            groupId,
                            "member-1",
                            new CreateUploadIntentRequest("img-" + idx + ".png", "image/png", 10_000L, null)
                    );
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();

            List<UploadIntentResponse> created = new ArrayList<>();
            int quotaRejections = 0;
            for (Future<UploadIntentResponse> f : futures) {
                try {
                    created.add(f.get(10, TimeUnit.SECONDS));
                } catch (Exception ex) {
                    if (ex.getCause() instanceof StorageQuotaExceededException) {
                        quotaRejections++;
                    } else {
                        throw ex;
                    }
                }
            }
            assertThat(created).hasSize(2);
            assertThat(quotaRejections).isEqualTo(2);

            StorageUsageResponse afterReserve = storageQuotaService.getGroupStorageUsage(groupId, "member-1");
            assertThat(afterReserve.reservedBytes()).isEqualTo(20_000L);
            assertThat(afterReserve.usedBytes()).isZero();
            assertThat(afterReserve.availableBytes()).isZero();

            // Complete first upload twice -> reconciled exactly once.
            UploadIntentResponse first = created.getFirst();
            String objectKey = mediaAssetRepository.findById(first.mediaAssetId()).orElseThrow().getObjectKey();
            when(minioStorageService.statObject(objectKey))
                    .thenReturn(new MinioStorageService.StoredObjectMetadata(10_000L, "image/png", "\"e\"", null));

            CompleteUploadResponse comp1 = uploadCompletionService.completeUpload(first.mediaAssetId(), "member-1", null);
            CompleteUploadResponse comp2 = uploadCompletionService.completeUpload(first.mediaAssetId(), "member-1", null);
            assertThat(comp1.mediaStatus()).isEqualTo(MediaStatus.UPLOADED);
            assertThat(comp2.uploadSessionStatus()).isEqualTo(UploadSessionStatus.COMPLETED);

            StorageUsageResponse afterComplete = storageQuotaService.getGroupStorageUsage(groupId, "member-1");
            assertThat(afterComplete.usedBytes()).isEqualTo(10_000L);
            assertThat(afterComplete.reservedBytes()).isEqualTo(10_000L);
            assertThat(afterComplete.availableBytes()).isZero();
            assertThat(afterComplete.usedPercentage()).isEqualTo(50.0);
            assertThat(afterComplete.assetCount()).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void cleansExpiredAndPermanentFailedReservationsInBoundedBatchesWhilePreservingRetryableAndHandlingRollback() {
        String groupId = newTestGroup("it-quota-clean");
        doNothing().when(groupAuthorizationClient).verifyReadPermission(groupId, "member-1");
        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, "member-1");
        mockMinioUpload(groupId);

        UploadIntentResponse exp1 = uploadSessionService.createUploadIntent(
                groupId, "member-1", new CreateUploadIntentRequest("e1.png", "image/png", 1_000L, null));
        UploadIntentResponse exp2 = uploadSessionService.createUploadIntent(
                groupId, "member-1", new CreateUploadIntentRequest("e2.png", "image/png", 2_000L, null));
        UploadIntentResponse exp3 = uploadSessionService.createUploadIntent(
                groupId, "member-1", new CreateUploadIntentRequest("e3.png", "image/png", 3_000L, null));
        UploadIntentResponse retryable = uploadSessionService.createUploadIntent(
                groupId, "member-1", new CreateUploadIntentRequest("retry.png", "image/png", 4_000L, null));
        UploadIntentResponse permFail = uploadSessionService.createUploadIntent(
                groupId, "member-1", new CreateUploadIntentRequest("fail.png", "image/png", 5_000L, null));

        // Total reserved = 15,000
        assertThat(storageQuotaService.getGroupStorageUsage(groupId, "member-1").reservedBytes()).isEqualTo(15_000L);

        // Retryable failure on active session -> keeps reservation!
        FailureOutcome retryOutcome = cleanupStateService.recordSessionFailure(retryable.uploadSessionId(), false, "Temporary glitch");
        assertThat(retryOutcome.released()).isFalse();
        assertThat(storageQuotaService.getGroupStorageUsage(groupId, "member-1").reservedBytes()).isEqualTo(15_000L);

        // Permanent failure on session -> releases 5,000 immediately!
        FailureOutcome permOutcome = cleanupStateService.recordSessionFailure(permFail.uploadSessionId(), true, "Permanent client abort");
        assertThat(permOutcome.released()).isTrue();
        assertThat(storageQuotaService.getGroupStorageUsage(groupId, "member-1").reservedBytes()).isEqualTo(10_000L);

        // Backdate expiration on exp1, exp2, exp3, and retryable's asset is marked FAILED_RETRYABLE
        Instant past = Instant.now().minusSeconds(60);
        backdateSession(exp1.uploadSessionId(), past.minusSeconds(3));
        backdateSession(exp2.uploadSessionId(), past.minusSeconds(2));
        backdateSession(exp3.uploadSessionId(), past.minusSeconds(1));
        backdateSession(retryable.uploadSessionId(), past);
        MediaAsset retryAsset = mediaAssetRepository.findById(retryable.mediaAssetId()).orElseThrow();
        retryAsset.setStatus(MediaStatus.FAILED_RETRYABLE);
        mediaAssetRepository.saveAndFlush(retryAsset);

        // Verify rollback safety before letting cleanup commit
        doAnswer(inv -> {
            MediaAuditLog log = inv.getArgument(0);
            if ("UPLOAD_SESSION_EXPIRED".equals(log.getAction()) && exp1.uploadSessionId().equals(log.getTargetId())) {
                throw new IllegalStateException("Simulated audit failure");
            }
            return inv.callRealMethod();
        }).when(mediaAuditLogRepository).save(any(MediaAuditLog.class));

        assertThatThrownBy(() -> cleanupStateService.releaseIfEligible(exp1.uploadSessionId(), Instant.now()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(uploadSessionRepository.findById(exp1.uploadSessionId()).orElseThrow().getStatus())
                .isEqualTo(UploadSessionStatus.INITIATED);
        assertThat(storageQuotaService.getGroupStorageUsage(groupId, "member-1").reservedBytes()).isEqualTo(10_000L);
        Mockito.reset(mediaAuditLogRepository);

        // Bounded batch of 2 -> releases exp1 (1,000) and exp2 (2,000), leaving exp3 (3,000) + retryable (4,000)
        CleanupBatchSummary pass1 = cleanupService.cleanupStaleReservations(2);
        assertThat(pass1.scannedCount()).isEqualTo(2);
        assertThat(pass1.releasedCount()).isEqualTo(2);
        assertThat(pass1.releasedBytes()).isEqualTo(3_000L);
        assertThat(storageQuotaService.getGroupStorageUsage(groupId, "member-1").reservedBytes()).isEqualTo(7_000L);

        // Second pass of 2 -> releases exp3 (3,000), skips retryable (FAILED_RETRYABLE retains 4,000)
        CleanupBatchSummary pass2 = cleanupService.cleanupStaleReservations(2);
        assertThat(pass2.releasedCount()).isEqualTo(1);
        assertThat(pass2.releasedBytes()).isEqualTo(3_000L);
        assertThat(storageQuotaService.getGroupStorageUsage(groupId, "member-1").reservedBytes()).isEqualTo(4_000L);

        // Duplicate pass -> zero releases
        CleanupBatchSummary pass3 = cleanupService.cleanupStaleReservations(10);
        assertThat(pass3.releasedCount()).isZero();
        assertThat(pass3.releasedBytes()).isZero();
        assertThat(storageQuotaService.getGroupStorageUsage(groupId, "member-1").reservedBytes()).isEqualTo(4_000L);
    }

    @Test
    void serializesCompletionRacingWithCleanupWithoutDoubleReleaseOrDoubleCount() throws Exception {
        String groupId = newTestGroup("it-quota-race");
        doNothing().when(groupAuthorizationClient).verifyReadPermission(groupId, "member-1");
        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, "member-1");
        mockMinioUpload(groupId);

        UploadIntentResponse intent = uploadSessionService.createUploadIntent(
                groupId, "member-1", new CreateUploadIntentRequest("race.png", "image/png", 4_096L, null));
        String objectKey = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow().getObjectKey();
        when(minioStorageService.statObject(objectKey))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(4_096L, "image/png", "\"e\"", null));

        // Expired 1s ago so both completeUpload and cleanup compete on the MediaAsset row lock.
        backdateSession(intent.uploadSessionId(), Instant.now().minusSeconds(1));

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Callable<String> completeTask = () -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                try {
                    uploadCompletionService.completeUpload(intent.mediaAssetId(), "member-1", null);
                    return "COMPLETED";
                } catch (UploadSessionExpiredException | InvalidUploadStateException ex) {
                    return "EXPIRED_OR_INVALID";
                }
            };
            Callable<String> cleanupTask = () -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return cleanupStateService.releaseIfEligible(intent.uploadSessionId(), Instant.now()).released()
                        ? "CLEANED_UP"
                        : "SKIPPED";
            };

            Future<String> compFuture = executor.submit(completeTask);
            Future<String> cleanFuture = executor.submit(cleanupTask);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            String compResult = compFuture.get(10, TimeUnit.SECONDS);
            String cleanResult = cleanFuture.get(10, TimeUnit.SECONDS);

            assertThat(compResult).isEqualTo("EXPIRED_OR_INVALID");
            assertThat(cleanResult).isEqualTo("CLEANED_UP");

            StorageUsageResponse finalUsage = storageQuotaService.getGroupStorageUsage(groupId, "member-1");
            assertThat(finalUsage.usedBytes()).isZero();
            assertThat(finalUsage.reservedBytes()).isZero();
            assertThat(finalUsage.assetCount()).isZero();
        } finally {
            executor.shutdownNow();
        }
    }

    private void backdateSession(UUID sessionId, Instant expiresAt) {
        UploadSession session = uploadSessionRepository.findById(sessionId).orElseThrow();
        session.setExpiresAt(expiresAt);
        uploadSessionRepository.saveAndFlush(session);
    }

    private String newTestGroup(String prefix) {
        String id = prefix + "-" + UUID.randomUUID();
        groupsToCleanup.add(id);
        return id;
    }

    private void mockMinioUpload(String groupId) {
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/originals"))
                .thenAnswer(inv -> "groups/" + groupId + "/originals/" + UUID.randomUUID());
        when(minioStorageService.generatePresignedPostUpload(
                anyString(), anyString(), anyLong(), anyLong(), any(Duration.class)))
                .thenAnswer(inv -> new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media",
                        Map.of("key", inv.getArgument(0))
                ));
    }
}
