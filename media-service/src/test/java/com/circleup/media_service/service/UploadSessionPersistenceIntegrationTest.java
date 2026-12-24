package com.circleup.media_service.service;

import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.StorageUsage;
import com.circleup.media_service.entity.UploadSession;
import com.circleup.media_service.entity.UploadSessionStatus;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.exception.StorageQuotaExceededException;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;

@SpringBootTest
class UploadSessionPersistenceIntegrationTest {

    @Autowired
    private UploadSessionService uploadSessionService;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private UploadSessionRepository uploadSessionRepository;

    @Autowired
    private StorageUsageRepository storageUsageRepository;

    @Autowired
    private MediaAuditLogRepository mediaAuditLogRepository;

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

        List<MediaAsset> assets = mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(
                testGroupId,
                MediaStatus.PENDING_UPLOAD
        );
        for (MediaAsset asset : assets) {
            List<UploadSession> sessions = uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(asset.getId());
            uploadSessionRepository.deleteAll(sessions);
        }
        mediaAssetRepository.deleteAll(assets);

        storageUsageRepository.findByGroupId(testGroupId).ifPresent(storageUsageRepository::delete);
    }

    @Test
    void persistsMediaAssetUploadSessionQuotaReservationAndAuditLogInPostgres() {
        testGroupId = "it-group-" + UUID.randomUUID();
        String opaqueKey = "groups/" + testGroupId + "/originals/" + UUID.randomUUID();

        doNothing().when(groupAuthorizationClient).verifyUploadPermission(testGroupId, "actor-it-1");
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey("groups/" + testGroupId + "/originals"))
                .thenReturn(opaqueKey);
        when(minioStorageService.generatePresignedPostUpload(
                eq(opaqueKey), eq("image/png"), eq(1L), eq(ImageValidationService.MAX_FILE_SIZE_BYTES), any(Duration.class)))
                .thenReturn(new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media",
                        Map.of("key", opaqueKey, "Content-Type", "image/png", "policy", "p", "x-amz-signature", "s")
                ));

        UploadIntentResponse response = uploadSessionService.createUploadIntent(
                testGroupId,
                "actor-it-1",
                new CreateUploadIntentRequest("group-photo.png", "image/png", 4096L, "Integration photo")
        );

        MediaAsset persistedAsset = mediaAssetRepository.findById(response.mediaAssetId()).orElseThrow();
        assertThat(persistedAsset.getGroupId()).isEqualTo(testGroupId);
        assertThat(persistedAsset.getUploadedBy()).isEqualTo("actor-it-1");
        assertThat(persistedAsset.getObjectKey()).isEqualTo(opaqueKey);
        assertThat(persistedAsset.getStatus()).isEqualTo(MediaStatus.PENDING_UPLOAD);
        assertThat(persistedAsset.getScanStatus()).isEqualTo(ScanStatus.PENDING);
        assertThat(persistedAsset.getSizeBytes()).isEqualTo(4096L);
        assertThat(persistedAsset.getWidth()).isNull();
        assertThat(persistedAsset.getHeight()).isNull();

        UploadSession persistedSession = uploadSessionRepository.findById(response.uploadSessionId()).orElseThrow();
        assertThat(persistedSession.getMediaAsset().getId()).isEqualTo(persistedAsset.getId());
        assertThat(persistedSession.getStatus()).isEqualTo(UploadSessionStatus.INITIATED);
        assertThat(persistedSession.getExpectedSizeBytes()).isEqualTo(4096L);
        assertThat(persistedSession.getReservedBytes()).isEqualTo(4096L);
        assertThat(Duration.between(persistedSession.getCreatedAt(), persistedSession.getExpiresAt()))
                .isEqualTo(Duration.ofSeconds(300));

        StorageUsage persistedUsage = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
        assertThat(persistedUsage.getReservedBytes()).isEqualTo(4096L);
        assertThat(persistedUsage.getUsedBytes()).isZero();

        List<MediaAuditLog> auditLogs = mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(testGroupId);
        assertThat(auditLogs).hasSize(1);
        assertThat(auditLogs.getFirst().getAction()).isEqualTo("UPLOAD_INTENT_CREATED");
        assertThat(auditLogs.getFirst().getTargetId()).isEqualTo(persistedSession.getId());
    }

    @Test
    void rollsBackDatabaseWritesAndQuotaReservationWhenPresignedPostGenerationFails() {
        testGroupId = "it-rollback-" + UUID.randomUUID();
        String opaqueKey = "groups/" + testGroupId + "/originals/" + UUID.randomUUID();

        doNothing().when(groupAuthorizationClient).verifyUploadPermission(testGroupId, "actor-it-2");
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey("groups/" + testGroupId + "/originals"))
                .thenReturn(opaqueKey);
        when(minioStorageService.generatePresignedPostUpload(
                anyString(), eq("image/jpeg"), anyLong(), anyLong(), any(Duration.class)))
                .thenThrow(new StorageException("Simulated MinIO signing failure"));

        assertThatThrownBy(() -> uploadSessionService.createUploadIntent(
                testGroupId,
                "actor-it-2",
                new CreateUploadIntentRequest("trip.jpg", "image/jpeg", 8192L, null)))
                .isInstanceOf(StorageException.class);

        assertThat(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(
                testGroupId, MediaStatus.PENDING_UPLOAD)).isEmpty();
        assertThat(storageUsageRepository.findByGroupId(testGroupId)).isEmpty();
        assertThat(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(testGroupId)).isEmpty();
    }

    @Test
    void handlesSimultaneousFirstTimeGroupQuotaInitializationSafely() throws Exception {
        testGroupId = "it-first-" + UUID.randomUUID();
        int threadCount = 5;

        doNothing().when(groupAuthorizationClient).verifyUploadPermission(eq(testGroupId), anyString());
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey("groups/" + testGroupId + "/originals"))
                .thenAnswer(inv -> "groups/" + testGroupId + "/originals/" + UUID.randomUUID());
        when(minioStorageService.generatePresignedPostUpload(
                anyString(), eq("image/png"), eq(1L), eq(ImageValidationService.MAX_FILE_SIZE_BYTES), any(Duration.class)))
                .thenAnswer(inv -> new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media",
                        Map.of("key", inv.getArgument(0), "Content-Type", "image/png", "policy", "p", "x-amz-signature", "s")
                ));

        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<UploadIntentResponse>> futures = new ArrayList<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(threadCount)) {
            for (int i = 0; i < threadCount; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return uploadSessionService.createUploadIntent(
                            testGroupId,
                            "actor-" + idx,
                            new CreateUploadIntentRequest("photo-" + idx + ".png", "image/png", 2048L, null)
                    );
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<UploadIntentResponse> future : futures) {
                UploadIntentResponse resp = future.get(15, TimeUnit.SECONDS);
                assertThat(resp.uploadMethod()).isEqualTo("POST");
            }
        }

        StorageUsage persistedUsage = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
        assertThat(persistedUsage.getReservedBytes()).isEqualTo(threadCount * 2048L);
        assertThat(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(
                testGroupId, MediaStatus.PENDING_UPLOAD)).hasSize(threadCount);
    }

    @Test
    void enforcesQuotaUnderConcurrentContentionWithPessimisticLocking() throws Exception {
        testGroupId = "it-quota-race-" + UUID.randomUUID();
        StorageUsage seeded = new StorageUsage();
        seeded.setGroupId(testGroupId);
        seeded.setQuotaLimitBytes(2500L);
        seeded.setUsedBytes(0L);
        seeded.setReservedBytes(0L);
        storageUsageRepository.save(seeded);

        doNothing().when(groupAuthorizationClient).verifyUploadPermission(eq(testGroupId), anyString());
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey("groups/" + testGroupId + "/originals"))
                .thenAnswer(inv -> "groups/" + testGroupId + "/originals/" + UUID.randomUUID());
        when(minioStorageService.generatePresignedPostUpload(
                anyString(), eq("image/jpeg"), eq(1L), eq(ImageValidationService.MAX_FILE_SIZE_BYTES), any(Duration.class)))
                .thenAnswer(inv -> new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media",
                        Map.of("key", inv.getArgument(0), "Content-Type", "image/jpeg", "policy", "p", "x-amz-signature", "s")
                ));

        int threadCount = 5;
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger quotaRejected = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(threadCount)) {
            for (int i = 0; i < threadCount; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        uploadSessionService.createUploadIntent(
                                testGroupId,
                                "actor-" + idx,
                                new CreateUploadIntentRequest("img-" + idx + ".jpg", "image/jpeg", 1000L, null)
                        );
                        succeeded.incrementAndGet();
                    } catch (StorageQuotaExceededException ex) {
                        quotaRejected.incrementAndGet();
                    }
                    return null;
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<?> future : futures) {
                future.get(15, TimeUnit.SECONDS);
            }
        }

        assertThat(succeeded.get()).isEqualTo(2);
        assertThat(quotaRejected.get()).isEqualTo(3);

        StorageUsage finalUsage = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
        assertThat(finalUsage.getReservedBytes()).isEqualTo(2000L);
        assertThat(finalUsage.getUsedBytes() + finalUsage.getReservedBytes()).isLessThanOrEqualTo(2500L);
        assertThat(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(
                testGroupId, MediaStatus.PENDING_UPLOAD)).hasSize(2);
    }
}
