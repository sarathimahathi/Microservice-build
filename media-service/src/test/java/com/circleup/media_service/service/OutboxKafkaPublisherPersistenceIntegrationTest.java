package com.circleup.media_service.service;

import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.OutboxEvent;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import com.circleup.media_service.service.OutboxPublishStateService.ClaimedOutboxEvent;
import com.circleup.media_service.service.OutboxPublishStateService.MarkPublishedOutcome;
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
import java.util.concurrent.CompletableFuture;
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
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
    "media.processing.scheduler-enabled=false",
    "media.upload.cleanup-enabled=false",
    "media.outbox.publisher.enabled=true",
    "media.outbox.publisher.topic=circleup.media.lifecycle.test",
    "media.outbox.publisher.initial-delay-ms=600000",
    "media.outbox.publisher.max-retries=2",
    "media.outbox.publisher.initial-backoff-ms=5000",
    "spring.kafka.bootstrap-servers=mock-broker:9092"
})
class OutboxKafkaPublisherPersistenceIntegrationTest {

    @Autowired
    private OutboxKafkaPublisher publisher;

    @Autowired
    private OutboxPublishStateService publishStateService;

    @Autowired
    private UploadSessionService uploadSessionService;

    @Autowired
    private UploadCompletionService uploadCompletionService;

    @Autowired
    private MediaProcessingWorker processingWorker;

    @Autowired
    private MediaManagementService mediaManagementService;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private MediaThumbnailRepository mediaThumbnailRepository;

    @Autowired
    private UploadSessionRepository uploadSessionRepository;

    @Autowired
    private StorageUsageRepository storageUsageRepository;

    @Autowired
    private MediaAuditLogRepository mediaAuditLogRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @MockitoBean
    private KafkaTemplate<Object, Object> kafkaTemplate;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

    @MockitoBean
    private MinioStorageService minioStorageService;

    @MockitoBean
    private ClamAvScanService clamAvScanService;

    private final List<String> groupsToCleanup = new ArrayList<>();

    @AfterEach
    void cleanupTestRecords() {
        for (String groupId : groupsToCleanup) {
            mediaAuditLogRepository.deleteAll(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(groupId));

            List<MediaAsset> assets = new ArrayList<>();
            for (MediaStatus status : MediaStatus.values()) {
                assets.addAll(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(groupId, status));
            }
            for (MediaAsset asset : assets) {
                mediaThumbnailRepository.deleteAll(mediaThumbnailRepository.findByMediaAssetId(asset.getId()));
                outboxEventRepository.deleteAll(
                        outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("MEDIA_ASSET", asset.getId()));
                uploadSessionRepository.deleteAll(
                        uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(asset.getId()));
            }
            mediaAssetRepository.deleteAll(assets);
            storageUsageRepository.findByGroupId(groupId).ifPresent(storageUsageRepository::delete);
        }
        groupsToCleanup.clear();
    }

    @Test
    void publishesOnlyExternalLifecycleEventsWithoutInterferingWithInternalProcessing() throws Exception {
        String groupId = newTestGroup("it-outbox-pub");
        byte[] png = createPng(320, 240);
        MediaAsset uploadedAsset = createCompletedUpload(groupId, "actor-pub", png);

        // 1. Before internal worker runs, only MEDIA_UPLOAD_COMPLETED exists.
        // External publisher MUST NOT claim or publish MEDIA_UPLOAD_COMPLETED.
        assertThat(publisher.publishPendingBatch()).isZero();
        List<OutboxEvent> beforeProcessing = outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("MEDIA_ASSET", uploadedAsset.getId());
        assertThat(beforeProcessing).hasSize(1);
        assertThat(beforeProcessing.getFirst().getEventType()).isEqualTo("MEDIA_UPLOAD_COMPLETED");
        assertThat(beforeProcessing.getFirst().getPublishedAt()).isNull();

        // 2. Internal processing worker still claims MEDIA_UPLOAD_COMPLETED and emits MEDIA_READY.
        when(minioStorageService.downloadObject(uploadedAsset.getObjectKey())).thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class))).thenReturn(ClamAvScanResult.clean(8));
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/thumbnails/" + uploadedAsset.getId()))
                .thenAnswer(inv -> "groups/" + groupId + "/thumbnails/" + uploadedAsset.getId() + "/" + UUID.randomUUID());

        assertThat(processingWorker.processPendingBatch()).isEqualTo(1);

        // 3. External publisher publishes MEDIA_READY once and marks published_at.
        when(kafkaTemplate.send(eq("circleup.media.lifecycle.test"), eq(uploadedAsset.getId().toString()), anyString()))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        assertThat(publisher.publishPendingBatch()).isEqualTo(1);
        assertThat(publisher.publishPendingBatch()).isZero();

        List<OutboxEvent> afterPublish = outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("MEDIA_ASSET", uploadedAsset.getId());
        assertThat(afterPublish).extracting(OutboxEvent::getEventType)
                .containsExactly("MEDIA_UPLOAD_COMPLETED", "MEDIA_READY");
        assertThat(afterPublish).allSatisfy(evt -> {
            assertThat(evt.getPublishedAt()).isNotNull();
            assertThat(evt.getClaimToken()).isNull();
        });
        verify(kafkaTemplate, times(1))
                .send(eq("circleup.media.lifecycle.test"), eq(uploadedAsset.getId().toString()), anyString());
    }

    @Test
    void enforcesBackoffPreventsConcurrentDuplicateClaimsAndRejectsStaleTokensInPostgres() throws Exception {
        String groupId = newTestGroup("it-outbox-conc");
        UUID agg1 = UUID.randomUUID();
        UUID agg2 = UUID.randomUUID();
        UUID agg3 = UUID.randomUUID();

        OutboxEvent ready1 = persistOutbox("MEDIA_READY", agg1);
        OutboxEvent rejected1 = persistOutbox("MEDIA_REJECTED", agg2);
        OutboxEvent internalOnly = persistOutbox("MEDIA_UPLOAD_COMPLETED", agg3);

        // 1. Concurrent publishers claim disjoint events via FOR UPDATE SKIP LOCKED
        CompletableFuture<SendResult<Object, Object>> okFuture =
                CompletableFuture.completedFuture(mock(SendResult.class));
        when(kafkaTemplate.send(eq("circleup.media.lifecycle.test"), anyString(), anyString()))
                .thenReturn(okFuture);

        int threads = 4;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger totalPublished = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    totalPublished.addAndGet(publisher.publishPendingBatch());
                    return null;
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        }

        assertThat(totalPublished.get()).isEqualTo(2);
        verify(kafkaTemplate, times(2)).send(eq("circleup.media.lifecycle.test"), anyString(), anyString());
        assertThat(outboxEventRepository.findById(ready1.getId()).orElseThrow().getPublishedAt()).isNotNull();
        assertThat(outboxEventRepository.findById(rejected1.getId()).orElseThrow().getPublishedAt()).isNotNull();
        assertThat(outboxEventRepository.findById(internalOnly.getId()).orElseThrow().getPublishedAt()).isNull();

        // 2. Backoff prevents immediate reclaim after failure + expired lease reclaimed invalidates stale claim token
        OutboxEvent failEvent = persistOutbox("MEDIA_READY", UUID.randomUUID());
        CompletableFuture<SendResult<Object, Object>> failFuture = new CompletableFuture<>();
        failFuture.completeExceptionally(new RuntimeException("Broker down"));
        when(kafkaTemplate.send(eq("circleup.media.lifecycle.test"), eq(failEvent.getAggregateId().toString()), anyString()))
                .thenReturn(failFuture);

        assertThat(publisher.publishPendingBatch()).isEqualTo(1);
        OutboxEvent afterFail = outboxEventRepository.findById(failEvent.getId()).orElseThrow();
        assertThat(afterFail.getRetryCount()).isEqualTo(1);
        assertThat(afterFail.getPublishedAt()).isNull();
        assertThat(afterFail.getNextAttemptAt()).isAfter(Instant.now());

        // Immediate poll skips due to backoff
        assertThat(publisher.publishPendingBatch()).isZero();

        // Make eligible and simulate expired lease overtaken by new claim
        afterFail.setNextAttemptAt(Instant.now().minusSeconds(5));
        afterFail.setClaimToken(UUID.randomUUID());
        afterFail.setLockedUntil(Instant.now().minusSeconds(5));
        outboxEventRepository.saveAndFlush(afterFail);

        UUID staleToken = afterFail.getClaimToken();
        List<ClaimedOutboxEvent> reclaimed = publishStateService.claimPublishBatch();
        assertThat(reclaimed).hasSize(1);
        assertThat(reclaimed.getFirst().claimToken()).isNotEqualTo(staleToken);

        assertThat(publishStateService.markPublished(failEvent.getId(), staleToken))
                .isEqualTo(MarkPublishedOutcome.STALE_OR_NOT_FOUND);
        assertThat(outboxEventRepository.findById(failEvent.getId()).orElseThrow().getPublishedAt()).isNull();

        // Cleanup standalone outbox rows
        outboxEventRepository.deleteAllById(
                List.of(ready1.getId(), rejected1.getId(), internalOnly.getId(), failEvent.getId()));
    }

    @Test
    void publishesMediaDeletedEventOnceAndMarksPublishedInPostgres() throws Exception {
        String groupId = newTestGroup("it-outbox-del");
        byte[] png = createPng(320, 240);
        MediaAsset asset = createCompletedUpload(groupId, "actor-del", png);

        when(minioStorageService.downloadObject(asset.getObjectKey())).thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class))).thenReturn(ClamAvScanResult.clean(4));
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/thumbnails/" + asset.getId()))
                .thenAnswer(inv -> "groups/" + groupId + "/thumbnails/" + asset.getId() + "/" + UUID.randomUUID());
        assertThat(processingWorker.processPendingBatch()).isEqualTo(1);

        when(kafkaTemplate.send(eq("circleup.media.lifecycle.test"), eq(asset.getId().toString()), anyString()))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
        assertThat(publisher.publishPendingBatch()).isEqualTo(1);

        doNothing().when(groupAuthorizationClient).verifyWritePermission(groupId, "actor-del");
        mediaManagementService.deleteMedia(asset.getId(), "actor-del");

        assertThat(publisher.publishPendingBatch()).isEqualTo(1);
        assertThat(publisher.publishPendingBatch()).isZero();

        List<OutboxEvent> deletedEvents = outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("MEDIA_ASSET", asset.getId())
                .stream()
                .filter(evt -> "MEDIA_DELETED".equals(evt.getEventType()))
                .toList();
        assertThat(deletedEvents).hasSize(1);
        assertThat(deletedEvents.getFirst().getPublishedAt()).isNotNull();
        assertThat(deletedEvents.getFirst().getClaimToken()).isNull();
    }

    private OutboxEvent persistOutbox(String eventType, UUID aggregateId) {
        OutboxEvent evt = new OutboxEvent();
        evt.setEventType(eventType);
        evt.setAggregateType("MEDIA_ASSET");
        evt.setAggregateId(aggregateId);
        evt.setSchemaVersion(1);
        evt.setPayload("{\"eventType\":\"" + eventType + "\",\"mediaAssetId\":\"" + aggregateId + "\"}");
        evt.setRetryCount(0);
        evt.setNextAttemptAt(Instant.now().minusSeconds(1));
        return outboxEventRepository.saveAndFlush(evt);
    }

    private MediaAsset createCompletedUpload(String groupId, String actor, byte[] png) {
        String key = "groups/" + groupId + "/originals/" + UUID.randomUUID();
        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, actor);
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/originals")).thenReturn(key);
        when(minioStorageService.generatePresignedPostUpload(
                eq(key), eq("image/png"), eq(1L), eq(ImageValidationService.MAX_FILE_SIZE_BYTES), any(Duration.class)))
                .thenReturn(new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media", Map.of("key", key)));

        UploadIntentResponse intent = uploadSessionService.createUploadIntent(
                groupId, actor, new CreateUploadIntentRequest("pub.png", "image/png", (long) png.length, null));

        when(minioStorageService.statObject(key))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(png.length, "image/png", "\"e\"", null));
        uploadCompletionService.completeUpload(intent.mediaAssetId(), actor, null);
        return mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
    }

    private byte[] createPng(int width, int height) throws Exception {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.BLUE);
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private String newTestGroup(String prefix) {
        String id = prefix + "-" + UUID.randomUUID();
        groupsToCleanup.add(id);
        return id;
    }
}
