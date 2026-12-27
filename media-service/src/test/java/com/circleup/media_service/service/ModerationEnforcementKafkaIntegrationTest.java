package com.circleup.media_service.service;

import com.circleup.media_service.dto.CompleteUploadRequest;
import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.Album;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.ModerationEnforcementOutcome;
import com.circleup.media_service.entity.OutboxEvent;
import com.circleup.media_service.entity.ProcessedModerationEvent;
import com.circleup.media_service.repository.AlbumItemRepository;
import com.circleup.media_service.repository.AlbumRepository;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.repository.ProcessedModerationEventRepository;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * End-to-end EmbeddedKafka + live PostgreSQL verification of the Step 2/3 moderation consumer
 * consuming exact Admin Service {@code ADMIN_ENFORCEMENT_REQUESTED} envelopes and enforcing takedowns.
 */
@SpringBootTest(properties = {
        "media.processing.scheduler-enabled=false",
        "media.upload.cleanup-enabled=false",
        "media.outbox.publisher.enabled=false",
        "media.moderation.consumer.enabled=true",
        "media.moderation.consumer.topic=" + ModerationEnforcementKafkaIntegrationTest.ENFORCEMENT_TOPIC,
        "media.moderation.consumer.group-id=media-service-moderation-it",
        "media.moderation.consumer.max-retry-attempts=1",
        "media.moderation.consumer.retry-backoff-ms=200",
        "spring.datasource.hikari.maximum-pool-size=4",
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
})
@EmbeddedKafka(
        partitions = 1,
        topics = { ModerationEnforcementKafkaIntegrationTest.ENFORCEMENT_TOPIC }
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ModerationEnforcementKafkaIntegrationTest {

    static final String ENFORCEMENT_TOPIC = "circleup.admin.enforcement.integration-test";

    @Autowired
    private EmbeddedKafkaBroker embeddedKafkaBroker;

    @Autowired
    private UploadSessionService uploadSessionService;

    @Autowired
    private UploadCompletionService uploadCompletionService;

    @Autowired
    private MediaProcessingWorker processingWorker;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private MediaThumbnailRepository mediaThumbnailRepository;

    @Autowired
    private AlbumRepository albumRepository;

    @Autowired
    private AlbumItemRepository albumItemRepository;

    @Autowired
    private StorageUsageRepository storageUsageRepository;

    @Autowired
    private UploadSessionRepository uploadSessionRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private MediaAuditLogRepository mediaAuditLogRepository;

    @Autowired
    private ProcessedModerationEventRepository processedModerationEventRepository;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

    @MockitoBean
    private MinioStorageService minioStorageService;

    @MockitoBean
    private ClamAvScanService clamAvScanService;

    private final List<String> groupsToCleanup = new ArrayList<>();

    @AfterEach
    void cleanupTestRecords() {
        Mockito.reset(groupAuthorizationClient, minioStorageService, clamAvScanService);
        for (String groupId : groupsToCleanup) {
            mediaAuditLogRepository.deleteAll(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(groupId));

            List<Album> albums = albumRepository.findByGroupIdOrderByCreatedAtDesc(groupId);
            for (Album album : albums) {
                album.setCoverMedia(null);
            }
            albumRepository.saveAllAndFlush(albums);
            for (Album album : albums) {
                albumItemRepository.deleteAll(
                        albumItemRepository.findByAlbumIdOrderBySortOrderAscCreatedAtAsc(album.getId()));
            }
            albumRepository.deleteAll(albums);

            List<MediaAsset> assets = new ArrayList<>();
            for (MediaStatus status : MediaStatus.values()) {
                assets.addAll(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(groupId, status));
            }
            for (MediaAsset asset : assets) {
                processedModerationEventRepository.deleteAll(
                        processedModerationEventRepository.findByMediaAssetIdOrderByProcessedAtDesc(asset.getId()));
                outboxEventRepository.deleteAll(
                        outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                                UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, asset.getId()));
                mediaThumbnailRepository.deleteAll(mediaThumbnailRepository.findByMediaAssetId(asset.getId()));
                uploadSessionRepository.deleteAll(
                        uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(asset.getId()));
            }
            mediaAssetRepository.deleteAll(assets);
            storageUsageRepository.findByGroupId(groupId).ifPresent(storageUsageRepository::delete);
        }
        groupsToCleanup.clear();
    }

    @Test
    void consumesAdminEnforcementEventAndEnforcesModerationAfterMalformedMessageIsSkipped() throws Exception {
        String groupId = "it-mod-kafka-" + UUID.randomUUID();
        groupsToCleanup.add(groupId);
        String owner = "uploader-kafka-1";
        byte[] png = createPng(320, 240);

        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, owner);
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey(eq("groups/" + groupId + "/originals")))
                .thenAnswer(inv -> "groups/" + groupId + "/originals/" + UUID.randomUUID());
        when(minioStorageService.generatePresignedPostUpload(
                any(), eq("image/png"), anyLong(), anyLong(), any()))
                .thenReturn(new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media", Map.of("key", "opaque")));

        UploadIntentResponse intent = uploadSessionService.createUploadIntent(
                groupId, owner, new CreateUploadIntentRequest("kafka.png", "image/png", (long) png.length, "Kafka caption"));
        MediaAsset pending = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
        when(minioStorageService.statObject(pending.getObjectKey()))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(
                        png.length, "image/png", "etag-kafka", null));
        uploadCompletionService.completeUpload(
                intent.mediaAssetId(), owner, new CompleteUploadRequest(intent.uploadSessionId()));

        when(minioStorageService.downloadObject(pending.getObjectKey()))
                .thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class)))
                .thenReturn(ClamAvScanResult.clean(png.length));
        when(minioStorageService.generateOpaqueObjectKey(
                eq("groups/" + groupId + "/thumbnails/" + pending.getId())))
                .thenAnswer(inv -> "groups/" + groupId + "/thumbnails/" + pending.getId() + "/" + UUID.randomUUID());
        doNothing().when(minioStorageService).uploadObject(any(), any(), anyLong(), any());
        assertThat(processingWorker.processPendingBatch()).isGreaterThanOrEqualTo(1);
        Mockito.reset(minioStorageService);

        Map<String, Object> producerProps = new HashMap<>(KafkaTestUtils.producerProps(embeddedKafkaBroker));
        producerProps.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        producerProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        DefaultKafkaProducerFactory<String, String> producerFactory =
                new DefaultKafkaProducerFactory<>(producerProps);
        KafkaTemplate<String, String> template = new KafkaTemplate<>(producerFactory);

        try {
            // 1. Send a poison message with non-UUID targetMediaId -> skipped as non-retryable without blocking partition
            UUID badReportId = UUID.randomUUID();
            String poisonEnvelope = adminEnvelopeJson(
                    UUID.randomUUID(), badReportId, UUID.randomUUID(), "invalid-media-uuid");
            template.send(ENFORCEMENT_TOPIC, "invalid-media-uuid", poisonEnvelope).get(5, TimeUnit.SECONDS);

            // 2. Send valid ADMIN_ENFORCEMENT_REQUESTED envelope matching AdminOutboxKafkaMessageMapper format
            UUID eventId = UUID.randomUUID();
            UUID reportId = UUID.randomUUID();
            UUID actionId = UUID.randomUUID();
            String validEnvelope = adminEnvelopeJson(eventId, reportId, actionId, pending.getId().toString());
            template.send(ENFORCEMENT_TOPIC, pending.getId().toString(), validEnvelope).get(5, TimeUnit.SECONDS);

            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (System.nanoTime() < deadline) {
                MediaAsset current = mediaAssetRepository.findById(pending.getId()).orElseThrow();
                if (current.getStatus() == MediaStatus.MODERATED_REMOVED) {
                    break;
                }
                Thread.sleep(100);
            }

            MediaAsset removed = mediaAssetRepository.findById(pending.getId()).orElseThrow();
            assertThat(removed.getStatus()).isEqualTo(MediaStatus.MODERATED_REMOVED);
            assertThat(storageUsageRepository.findByGroupId(groupId).orElseThrow().getUsedBytes()).isZero();
            ProcessedModerationEvent receipt = processedModerationEventRepository.findByEventId(eventId).orElseThrow();
            assertThat(receipt.getOutcome()).isEqualTo(ModerationEnforcementOutcome.REMOVED);

            List<OutboxEvent> deletedOutbox = outboxEventRepository
                    .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                            UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, pending.getId())
                    .stream()
                    .filter(evt -> MediaManagementStateService.EVENT_MEDIA_DELETED.equals(evt.getEventType()))
                    .toList();
            assertThat(deletedOutbox).hasSize(1);
            verify(minioStorageService).deleteObject(pending.getObjectKey());
        } finally {
            producerFactory.destroy();
        }
    }

    private String adminEnvelopeJson(UUID eventId, UUID reportId, UUID actionId, String targetMediaId) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "ADMIN_ENFORCEMENT_REQUESTED",
                  "schemaVersion": 1,
                  "occurredAt": "2026-12-25T08:45:00Z",
                  "aggregateType": "REPORT",
                  "aggregateId": "%s",
                  "correlationId": "corr-kafka-e2e-1",
                  "payload": {
                    "eventType": "ADMIN_ENFORCEMENT_REQUESTED",
                    "reportId": "%s",
                    "moderationActionId": "%s",
                    "targetType": "MEDIA",
                    "targetMediaId": "%s",
                    "enforcementInstruction": "CONTENT_REMOVAL_REQUESTED",
                    "actorId": "admin-kafka-1",
                    "reason": "Removed via Kafka enforcement",
                    "occurredAt": "2026-12-25T08:45:00Z",
                    "correlationId": "corr-kafka-e2e-1"
                  }
                }
                """.formatted(eventId, reportId, reportId, actionId, targetMediaId);
    }

    private byte[] createPng(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.RED);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(image, "png", baos);
        return baos.toByteArray();
    }
}
