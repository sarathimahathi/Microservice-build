package com.circleup.media_service.service;

import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.MediaThumbnail;
import com.circleup.media_service.entity.OutboxEvent;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.StorageUsage;
import com.circleup.media_service.entity.ThumbnailStatus;
import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.exception.StorageQuotaExceededException;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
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
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
    "media.processing.scheduler-enabled=false",
    "media.processing.max-retries=3",
    "media.processing.retry-delay-seconds=1"
})
class MediaProcessingPersistenceIntegrationTest {

    @Autowired
    private UploadSessionService uploadSessionService;

    @Autowired
    private UploadCompletionService uploadCompletionService;

    @Autowired
    private MediaProcessingWorker processingWorker;

    @Autowired
    private MediaProcessingStateService processingStateService;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private UploadSessionRepository uploadSessionRepository;

    @Autowired
    private StorageUsageRepository storageUsageRepository;

    @Autowired
    private MediaAuditLogRepository mediaAuditLogRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @MockitoSpyBean
    private MediaThumbnailRepository mediaThumbnailRepository;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

    @MockitoBean
    private MinioStorageService minioStorageService;

    @MockitoBean
    private ClamAvScanService clamAvScanService;

    private String testGroupId;

    @AfterEach
    void cleanupTestRecords() {
        if (testGroupId == null) {
            return;
        }
        mediaAuditLogRepository.deleteAll(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(testGroupId));

        List<MediaAsset> allAssets = new ArrayList<>();
        for (MediaStatus status : MediaStatus.values()) {
            allAssets.addAll(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(testGroupId, status));
        }
        for (MediaAsset asset : allAssets) {
            mediaThumbnailRepository.deleteAll(mediaThumbnailRepository.findByMediaAssetId(asset.getId()));
            outboxEventRepository.deleteAll(
                    outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("MEDIA_ASSET", asset.getId()));
            uploadSessionRepository.deleteAll(
                    uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(asset.getId()));
        }
        mediaAssetRepository.deleteAll(allAssets);
        storageUsageRepository.findByGroupId(testGroupId).ifPresent(storageUsageRepository::delete);
    }

    @Test
    void processesUploadedImageThroughValidationClamAvThumbnailsAndMarksReady() throws Exception {
        testGroupId = "it-proc-ok-" + UUID.randomUUID();
        byte[] imageBytes = createPng(800, 400);
        MediaAsset uploaded = createCompletedAsset(testGroupId, "actor-p1", "landscape.png", "image/png", imageBytes.length);

        when(minioStorageService.downloadObject(uploaded.getObjectKey())).thenReturn(new ByteArrayInputStream(imageBytes));
        when(clamAvScanService.scan(any(InputStream.class))).thenReturn(ClamAvScanResult.clean(10));
        when(minioStorageService.generateOpaqueObjectKey("groups/" + testGroupId + "/thumbnails/" + uploaded.getId()))
                .thenAnswer(inv -> "groups/" + testGroupId + "/thumbnails/" + uploaded.getId() + "/" + UUID.randomUUID());

        int claimed = processingWorker.processPendingBatch();
        assertThat(claimed).isEqualTo(1);
        assertThat(processingWorker.processPendingBatch()).isZero();

        MediaAsset readyAsset = mediaAssetRepository.findById(uploaded.getId()).orElseThrow();
        assertThat(readyAsset.getStatus()).isEqualTo(MediaStatus.READY);
        assertThat(readyAsset.getScanStatus()).isEqualTo(ScanStatus.CLEAN);
        assertThat(readyAsset.getScanResult()).isEqualTo("CLEAN");
        assertThat(readyAsset.getWidth()).isEqualTo(800);
        assertThat(readyAsset.getHeight()).isEqualTo(400);
        assertThat(readyAsset.getChecksumSha256()).hasSize(64);
        assertThat(readyAsset.getScannedAt()).isNotNull();

        List<MediaThumbnail> thumbs = mediaThumbnailRepository.findByMediaAssetId(uploaded.getId());
        assertThat(thumbs).hasSize(3);
        assertThat(thumbs).extracting(MediaThumbnail::getVariant)
                .containsExactlyInAnyOrder(ThumbnailVariant.SMALL, ThumbnailVariant.MEDIUM, ThumbnailVariant.LARGE);
        assertThat(thumbs).allMatch(t -> t.getStatus() == ThumbnailStatus.READY && t.getWidth() > 0 && t.getSizeBytes() > 0);

        List<OutboxEvent> events = outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                "MEDIA_ASSET", uploaded.getId());
        assertThat(events).extracting(OutboxEvent::getEventType)
                .containsExactly("MEDIA_UPLOAD_COMPLETED", "MEDIA_READY");
        assertThat(events.getFirst().getPublishedAt()).isNotNull();
        assertThat(events.getFirst().getClaimToken()).isNull();
    }

    @Test
    void rejectsCorruptAndInfectedMediaReleasesCommittedQuotaAndDeletesOriginals() throws Exception {
        testGroupId = "it-proc-rej-" + UUID.randomUUID();
        byte[] corrupt = "not-really-a-png-stream".getBytes();
        MediaAsset corruptAsset = createCompletedAsset(testGroupId, "actor-r1", "corrupt.png", "image/png", corrupt.length);

        byte[] validPng = createPng(100, 100);
        MediaAsset infectedAsset = createCompletedAsset(testGroupId, "actor-r2", "infected.png", "image/png", validPng.length);

        StorageUsage committedBeforeProcessing = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
        assertThat(committedBeforeProcessing.getUsedBytes()).isEqualTo(corrupt.length + validPng.length);
        assertThat(committedBeforeProcessing.getAssetCount()).isEqualTo(2);

        when(minioStorageService.downloadObject(corruptAsset.getObjectKey()))
                .thenReturn(new ByteArrayInputStream(corrupt));
        when(minioStorageService.downloadObject(infectedAsset.getObjectKey()))
                .thenReturn(new ByteArrayInputStream(validPng));
        when(clamAvScanService.scan(any(InputStream.class)))
                .thenReturn(ClamAvScanResult.infected("Eicar-Test-Signature", 4));

        int processed = processingWorker.processPendingBatch();
        assertThat(processed).isEqualTo(2);

        MediaAsset savedCorrupt = mediaAssetRepository.findById(corruptAsset.getId()).orElseThrow();
        assertThat(savedCorrupt.getStatus()).isEqualTo(MediaStatus.REJECTED);
        assertThat(savedCorrupt.getProcessingError()).contains("Image validation failed");
        assertThat(mediaThumbnailRepository.findByMediaAssetId(corruptAsset.getId())).isEmpty();

        MediaAsset savedInfected = mediaAssetRepository.findById(infectedAsset.getId()).orElseThrow();
        assertThat(savedInfected.getStatus()).isEqualTo(MediaStatus.REJECTED);
        assertThat(savedInfected.getScanStatus()).isEqualTo(ScanStatus.INFECTED);
        assertThat(savedInfected.getScanResult()).isEqualTo("Eicar-Test-Signature");
        assertThat(mediaThumbnailRepository.findByMediaAssetId(infectedAsset.getId())).isEmpty();

        StorageUsage afterRejection = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
        assertThat(afterRejection.getUsedBytes()).isZero();
        assertThat(afterRejection.getReservedBytes()).isZero();
        assertThat(afterRejection.getAssetCount()).isZero();

        verify(minioStorageService).deleteObject(corruptAsset.getObjectKey());
        verify(minioStorageService).deleteObject(infectedAsset.getObjectKey());

        assertThat(outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                "MEDIA_ASSET", corruptAsset.getId()))
                .extracting(OutboxEvent::getEventType)
                .containsExactly("MEDIA_UPLOAD_COMPLETED", "MEDIA_REJECTED");
        assertThat(outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                "MEDIA_ASSET", infectedAsset.getId()))
                .extracting(OutboxEvent::getEventType)
                .containsExactly("MEDIA_UPLOAD_COMPLETED", "MEDIA_REJECTED");
    }

    @Test
    void retriesUpToMaxRetriesRetainingQuotaAndReleasesQuotaPlusDeletesOriginalWhenExhausted() throws Exception {
        testGroupId = "it-proc-retry-" + UUID.randomUUID();
        byte[] png = createPng(200, 200);
        MediaAsset asset = createCompletedAsset(testGroupId, "actor-retry", "retry.png", "image/png", png.length);

        when(minioStorageService.downloadObject(asset.getObjectKey()))
                .thenAnswer(inv -> new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class)))
                .thenReturn(ClamAvScanResult.error("Scanner down", 5));

        for (int attempt = 1; attempt <= 3; attempt++) {
            assertThat(processingWorker.processPendingBatch()).isEqualTo(1);
            MediaAsset current = mediaAssetRepository.findById(asset.getId()).orElseThrow();
            assertThat(current.getStatus()).isEqualTo(MediaStatus.FAILED_RETRYABLE);
            assertThat(current.getScanStatus()).isEqualTo(ScanStatus.FAILED);
            assertThat(current.getRetryCount()).isEqualTo(attempt);

            StorageUsage duringRetry = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
            assertThat(duringRetry.getUsedBytes()).isEqualTo(png.length);
            assertThat(duringRetry.getAssetCount()).isEqualTo(1);
            verify(minioStorageService, never()).deleteObject(asset.getObjectKey());

            OutboxEvent trigger = outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                    "MEDIA_ASSET", asset.getId()).getFirst();
            assertThat(trigger.getPublishedAt()).isNull();
            trigger.setNextAttemptAt(Instant.now().minusSeconds(1));
            outboxEventRepository.save(trigger);
        }

        assertThat(processingWorker.processPendingBatch()).isEqualTo(1);
        MediaAsset exhausted = mediaAssetRepository.findById(asset.getId()).orElseThrow();
        assertThat(exhausted.getStatus()).isEqualTo(MediaStatus.REJECTED);
        assertThat(exhausted.getRetryCount()).isEqualTo(4);
        assertThat(mediaThumbnailRepository.findByMediaAssetId(asset.getId())).isEmpty();

        StorageUsage afterExhaustion = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
        assertThat(afterExhaustion.getUsedBytes()).isZero();
        assertThat(afterExhaustion.getAssetCount()).isZero();
        verify(minioStorageService).deleteObject(asset.getObjectKey());
    }

    @Test
    void rollsBackTransactionAndDeletesUploadedThumbnailsWhenThumbnailPersistenceFails() throws Exception {
        testGroupId = "it-proc-rb-" + UUID.randomUUID();
        byte[] png = createPng(300, 300);
        MediaAsset asset = createCompletedAsset(testGroupId, "actor-rb", "rb.png", "image/png", png.length);

        when(minioStorageService.downloadObject(asset.getObjectKey())).thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class))).thenReturn(ClamAvScanResult.clean(4));
        when(minioStorageService.generateOpaqueObjectKey("groups/" + testGroupId + "/thumbnails/" + asset.getId()))
                .thenReturn("groups/" + testGroupId + "/thumbnails/" + asset.getId() + "/t1",
                        "groups/" + testGroupId + "/thumbnails/" + asset.getId() + "/t2",
                        "groups/" + testGroupId + "/thumbnails/" + asset.getId() + "/t3");
        doThrow(new DataAccessResourceFailureException("Simulated DB thumbnail write failure"))
                .when(mediaThumbnailRepository).save(any(MediaThumbnail.class));

        processingWorker.processPendingBatch();

        MediaAsset afterFailure = mediaAssetRepository.findById(asset.getId()).orElseThrow();
        assertThat(afterFailure.getStatus()).isEqualTo(MediaStatus.FAILED_RETRYABLE);
        assertThat(afterFailure.getRetryCount()).isEqualTo(1);
        assertThat(mediaThumbnailRepository.findByMediaAssetId(asset.getId())).isEmpty();

        verify(minioStorageService).deleteObject("groups/" + testGroupId + "/thumbnails/" + asset.getId() + "/t1");
        verify(minioStorageService).deleteObject("groups/" + testGroupId + "/thumbnails/" + asset.getId() + "/t2");
        verify(minioStorageService).deleteObject("groups/" + testGroupId + "/thumbnails/" + asset.getId() + "/t3");
        verify(minioStorageService, never()).deleteObject(asset.getObjectKey());
    }

    @Test
    void allowsOnlyOneConcurrentWorkerToClaimAndProcessEachAsset() throws Exception {
        testGroupId = "it-proc-conc-" + UUID.randomUUID();
        byte[] png = createPng(320, 240);
        MediaAsset asset = createCompletedAsset(testGroupId, "actor-conc", "conc.png", "image/png", png.length);

        when(minioStorageService.downloadObject(asset.getObjectKey())).thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class))).thenReturn(ClamAvScanResult.clean(5));
        when(minioStorageService.generateOpaqueObjectKey("groups/" + testGroupId + "/thumbnails/" + asset.getId()))
                .thenAnswer(inv -> "groups/" + testGroupId + "/thumbnails/" + asset.getId() + "/" + UUID.randomUUID());

        int threads = 4;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger totalClaimed = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    totalClaimed.addAndGet(processingWorker.processPendingBatch());
                    return null;
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        }

        assertThat(totalClaimed.get()).isEqualTo(1);
        MediaAsset finalAsset = mediaAssetRepository.findById(asset.getId()).orElseThrow();
        assertThat(finalAsset.getStatus()).isEqualTo(MediaStatus.READY);
        assertThat(mediaThumbnailRepository.findByMediaAssetId(asset.getId())).hasSize(3);
        assertThat(outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                "MEDIA_ASSET", asset.getId()))
                .extracting(OutboxEvent::getEventType)
                .containsExactly("MEDIA_UPLOAD_COMPLETED", "MEDIA_READY");
    }

    @Test
    void exposesOnlyReadyAndCleanMediaInGroupVisibilityQueries() throws Exception {
        testGroupId = "it-proc-vis-" + UUID.randomUUID();
        byte[] png = createPng(160, 120);

        MediaAsset readyAsset = createCompletedAsset(testGroupId, "actor-v1", "ready.png", "image/png", png.length);
        when(minioStorageService.downloadObject(readyAsset.getObjectKey())).thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class))).thenReturn(ClamAvScanResult.clean(3));
        when(minioStorageService.generateOpaqueObjectKey("groups/" + testGroupId + "/thumbnails/" + readyAsset.getId()))
                .thenAnswer(inv -> "groups/" + testGroupId + "/thumbnails/" + readyAsset.getId() + "/" + UUID.randomUUID());
        processingWorker.processPendingBatch();

        // Pending upload
        UploadIntentResponse pendingIntent = createIntent(testGroupId, "actor-v2", "pending.png", "image/png", 1024L);
        // Uploaded (unprocessed)
        MediaAsset uploadedAsset = createCompletedAsset(testGroupId, "actor-v3", "uploaded.png", "image/png", png.length);
        // Rejected / infected
        MediaAsset rejectedAsset = createCompletedAsset(testGroupId, "actor-v4", "bad.png", "image/png", png.length);
        rejectedAsset.setStatus(MediaStatus.REJECTED);
        rejectedAsset.setScanStatus(ScanStatus.INFECTED);
        mediaAssetRepository.save(rejectedAsset);

        List<MediaAsset> visible = mediaAssetRepository.findByGroupIdAndStatusAndScanStatusOrderByCreatedAtDesc(
                testGroupId, MediaStatus.READY, ScanStatus.CLEAN);
        assertThat(visible).extracting(MediaAsset::getId).containsExactly(readyAsset.getId());

        assertThat(mediaAssetRepository.findByIdAndGroupIdAndStatusAndScanStatus(
                pendingIntent.mediaAssetId(), testGroupId, MediaStatus.READY, ScanStatus.CLEAN)).isEmpty();
        assertThat(mediaAssetRepository.findByIdAndGroupIdAndStatusAndScanStatus(
                uploadedAsset.getId(), testGroupId, MediaStatus.READY, ScanStatus.CLEAN)).isEmpty();
        assertThat(mediaAssetRepository.findByIdAndGroupIdAndStatusAndScanStatus(
                rejectedAsset.getId(), testGroupId, MediaStatus.READY, ScanStatus.CLEAN)).isEmpty();
    }

    @Test
    void doesNotDoubleDecrementQuotaOnRepeatedRejectionAndPreservesCommitWhenMinioCleanupFails() {
        testGroupId = "it-proc-idemp-" + UUID.randomUUID();
        byte[] corrupt = "invalid-bytes".getBytes();
        MediaAsset asset = createCompletedAsset(testGroupId, "actor-idem", "bad.png", "image/png", corrupt.length);

        List<MediaProcessingStateService.ClaimedProcessingTask> claimed = processingStateService.claimPendingBatch();
        assertThat(claimed).hasSize(1);
        MediaProcessingStateService.ClaimedProcessingTask task = claimed.getFirst();

        when(minioStorageService.downloadObject(asset.getObjectKey()))
                .thenReturn(new ByteArrayInputStream(corrupt));
        doThrow(new StorageException("MinIO delete failed"))
                .when(minioStorageService).deleteObject(asset.getObjectKey());

        // Process directly: first rejection commits & releases quota; post-commit MinIO failure stays non-fatal
        processingWorker.processClaimedTask(task);

        StorageUsage afterFirst = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
        assertThat(afterFirst.getUsedBytes()).isZero();
        assertThat(afterFirst.getAssetCount()).isZero();
        assertThat(mediaAssetRepository.findById(asset.getId()).orElseThrow().getStatus())
                .isEqualTo(MediaStatus.REJECTED);
        assertThat(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(testGroupId))
                .extracting(MediaAuditLog::getAction)
                .contains("REJECTED_OBJECT_CLEANUP_FAILED");

        // Repeated call with same task claim must be ignored without throwing or double-decrementing
        assertThat(processingStateService.markRejected(task, false, null, "Duplicate rejection"))
                .isEqualTo(MediaProcessingStateService.CompletionCommitOutcome.STALE_OR_ALREADY_HANDLED);
        assertThat(processingStateService.markRetryableOrRejected(task, false, "Duplicate retry exhausted"))
                .isEqualTo(MediaProcessingStateService.RetryDecision.IGNORED_STALE_CLAIM);

        StorageUsage afterRepeated = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
        assertThat(afterRepeated.getUsedBytes()).isZero();
        assertThat(afterRepeated.getAssetCount()).isZero();
    }

    @Test
    void handlesConcurrentRejectionAndNewUploadQuotaReservationSafely() throws Exception {
        testGroupId = "it-proc-quota-race-" + UUID.randomUUID();
        byte[] corrupt = "bad-image-payload-for-quota-race".getBytes();
        MediaAsset corruptAsset = createCompletedAsset(
                testGroupId, "actor-race-1", "bad-race.png", "image/png", corrupt.length);

        // Lock quota tightly to exactly corrupt.length bytes so new reservation cannot fit until rejection commits
        StorageUsage usage = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
        usage.setQuotaLimitBytes((long) corrupt.length);
        storageUsageRepository.saveAndFlush(usage);

        when(minioStorageService.downloadObject(corruptAsset.getObjectKey()))
                .thenReturn(new ByteArrayInputStream(corrupt));
        doNothing().when(groupAuthorizationClient).verifyUploadPermission(testGroupId, "actor-race-2");

        // Prepare second intent helper key before concurrent launch
        String nextKey = "groups/" + testGroupId + "/originals/" + UUID.randomUUID();
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey("groups/" + testGroupId + "/originals")).thenReturn(nextKey);
        when(minioStorageService.generatePresignedPostUpload(
                eq(nextKey), eq("image/png"), eq(1L), eq(ImageValidationService.MAX_FILE_SIZE_BYTES), any(Duration.class)))
                .thenReturn(new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media",
                        Map.of("key", nextKey, "Content-Type", "image/png", "policy", "p", "x-amz-signature", "s")
                ));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<Integer> workerFuture;
        Future<Boolean> reserveFuture;
        try {
            workerFuture = executor.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return processingWorker.processPendingBatch();
            });
            reserveFuture = executor.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                try {
                    uploadSessionService.createUploadIntent(
                            testGroupId,
                            "actor-race-2",
                            new CreateUploadIntentRequest("next.png", "image/png", (long) corrupt.length, null)
                    );
                    return true;
                } catch (StorageQuotaExceededException ex) {
                    return false;
                }
            });

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(workerFuture.get(15, TimeUnit.SECONDS)).isEqualTo(1);
            boolean reservedConcurrently = reserveFuture.get(15, TimeUnit.SECONDS);

            StorageUsage afterRace = storageUsageRepository.findByGroupId(testGroupId).orElseThrow();
            assertThat(afterRace.getUsedBytes()).isZero();
            assertThat(afterRace.getAssetCount()).isZero();
            if (reservedConcurrently) {
                assertThat(afterRace.getReservedBytes()).isEqualTo(corrupt.length);
            } else {
                assertThat(afterRace.getReservedBytes()).isZero();
                // Once rejection committed, freed quota must now allow the new reservation immediately
                UploadIntentResponse retryReserve = uploadSessionService.createUploadIntent(
                        testGroupId,
                        "actor-race-2",
                        new CreateUploadIntentRequest("next.png", "image/png", (long) corrupt.length, null)
                );
                assertThat(retryReserve.mediaAssetId()).isNotNull();
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private MediaAsset createCompletedAsset(
            String groupId, String actor, String filename, String mime, long sizeBytes
    ) {
        UploadIntentResponse intent = createIntent(groupId, actor, filename, mime, sizeBytes);
        String key = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow().getObjectKey();
        when(minioStorageService.statObject(key))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(sizeBytes, mime, "\"e\"", null));
        uploadCompletionService.completeUpload(intent.mediaAssetId(), actor, null);
        return mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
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

    private byte[] createPng(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.GREEN);
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
