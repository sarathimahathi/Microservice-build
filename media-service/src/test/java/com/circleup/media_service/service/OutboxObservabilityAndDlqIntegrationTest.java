package com.circleup.media_service.service;

import com.circleup.media_service.config.CorrelationIdFilter;
import com.circleup.media_service.config.CorrelationIdSupport;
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
import io.micrometer.core.instrument.MeterRegistry;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "media.processing.scheduler-enabled=false",
    "media.upload.cleanup-enabled=false",
    "media.outbox.publisher.enabled=true",
    "media.outbox.publisher.topic=" + OutboxObservabilityAndDlqIntegrationTest.TOPIC,
    "media.outbox.publisher.dlq-enabled=true",
    "media.outbox.publisher.dlq-topic=" + OutboxObservabilityAndDlqIntegrationTest.DLQ_TOPIC,
    "media.outbox.publisher.batch-size=5",
    "media.outbox.publisher.initial-delay-ms=600000",
    "media.outbox.publisher.send-timeout-ms=5000",
    "media.outbox.publisher.max-retries=2",
    "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
})
@EmbeddedKafka(
    partitions = 1,
    topics = {
        OutboxObservabilityAndDlqIntegrationTest.TOPIC,
        OutboxObservabilityAndDlqIntegrationTest.DLQ_TOPIC
    }
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OutboxObservabilityAndDlqIntegrationTest {

    static final String TOPIC = "circleup.media.lifecycle.obs-test";
    static final String DLQ_TOPIC = "circleup.media.lifecycle.obs-test.dlq";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private CorrelationIdFilter correlationIdFilter;

    @Autowired
    private EmbeddedKafkaBroker embeddedKafkaBroker;

    @Autowired
    private UploadSessionService uploadSessionService;

    @Autowired
    private MediaProcessingWorker processingWorker;

    @Autowired
    private OutboxKafkaPublisher publisher;

    @Autowired
    private OutboxPublishStateService publishStateService;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private MediaThumbnailRepository mediaThumbnailRepository;

    @Autowired
    private UploadSessionRepository uploadSessionRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private StorageUsageRepository storageUsageRepository;

    @Autowired
    private MediaAuditLogRepository mediaAuditLogRepository;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

    @MockitoBean
    private MinioStorageService minioStorageService;

    @MockitoBean
    private ClamAvScanService clamAvScanService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;
    private final List<String> groupsToCleanup = new ArrayList<>();
    private final List<UUID> standaloneOutboxToCleanup = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilters(correlationIdFilter)
                .apply(springSecurity())
                .build();
    }

    @AfterEach
    void cleanupTestRecords() {
        MDC.clear();
        for (UUID outboxId : standaloneOutboxToCleanup) {
            mediaAuditLogRepository.deleteAll(
                    mediaAuditLogRepository.findByTargetTypeAndTargetIdOrderByCreatedAtDesc(
                            OutboxPublishStateService.OUTBOX_EVENT_TARGET_TYPE, outboxId));
            outboxEventRepository.findById(outboxId).ifPresent(outboxEventRepository::delete);
        }
        standaloneOutboxToCleanup.clear();

        for (String groupId : groupsToCleanup) {
            mediaAuditLogRepository.deleteAll(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(groupId));
            List<MediaAsset> assets = new ArrayList<>();
            for (MediaStatus status : MediaStatus.values()) {
                assets.addAll(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(groupId, status));
            }
            for (MediaAsset asset : assets) {
                mediaThumbnailRepository.deleteAll(mediaThumbnailRepository.findByMediaAssetId(asset.getId()));
                outboxEventRepository.deleteAll(
                        outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                                "MEDIA_ASSET", asset.getId()));
                uploadSessionRepository.deleteAll(
                        uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(asset.getId()));
            }
            mediaAssetRepository.deleteAll(assets);
            storageUsageRepository.findByGroupId(groupId).ifPresent(storageUsageRepository::delete);
        }
        groupsToCleanup.clear();
    }

    @Test
    void propagatesCorrelationIdFromHttpCompletionThroughAsyncWorkerAndKafkaEnvelope() throws Exception {
        String groupId = "it-corr-" + UUID.randomUUID();
        groupsToCleanup.add(groupId);
        String actor = "corr-actor-1";
        byte[] png = createPng(320, 240);
        String key = "groups/" + groupId + "/originals/" + UUID.randomUUID();

        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, actor);
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/originals")).thenReturn(key);
        when(minioStorageService.generatePresignedPostUpload(
                eq(key), eq("image/png"), eq(1L), eq(ImageValidationService.MAX_FILE_SIZE_BYTES), any(Duration.class)))
                .thenReturn(new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media", Map.of("key", key)));
        when(minioStorageService.statObject(key))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(png.length, "image/png", "\"etag\"", null));

        UploadIntentResponse intent = uploadSessionService.createUploadIntent(
                groupId, actor, new CreateUploadIntentRequest("corr.png", "image/png", (long) png.length, null));

        String requestCorrelationId = "req-trace-abc-999";
        mockMvc.perform(post("/api/v1/media/{mediaId}/complete", intent.mediaAssetId())
                        .header(CorrelationIdSupport.HEADER_REQUEST_ID, requestCorrelationId)
                        .with(jwt().jwt(t -> t.subject(actor)))
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdSupport.HEADER_CORRELATION_ID, requestCorrelationId));

        assertThat(MDC.get(CorrelationIdSupport.MDC_KEY)).isNull();

        when(minioStorageService.downloadObject(key)).thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class))).thenReturn(ClamAvScanResult.clean(4));
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/thumbnails/" + intent.mediaAssetId()))
                .thenAnswer(inv -> "groups/" + groupId + "/thumbnails/" + intent.mediaAssetId() + "/" + UUID.randomUUID());

        assertThat(processingWorker.processPendingBatch()).isEqualTo(1);
        assertThat(MDC.get(CorrelationIdSupport.MDC_KEY)).isNull();

        List<OutboxEvent> events = outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                "MEDIA_ASSET", intent.mediaAssetId());
        assertThat(events).hasSize(2);
        assertThat(events).allSatisfy(evt -> assertThat(evt.getCorrelationId()).isEqualTo(requestCorrelationId));

        double beforePublished = meterRegistry.get(OutboxMetricsService.METRIC_PUBLISHED).counter().count();
        try (Consumer<String, String> consumer = createConsumer("obs-corr-" + UUID.randomUUID())) {
            subscribeAndSeekToEnd(consumer, TOPIC);
            assertThat(publisher.publishPendingBatch()).isEqualTo(1);

            List<ConsumerRecord<String, String>> records = collectRecords(consumer, 1, Duration.ofSeconds(10));
            assertThat(records).hasSize(1);
            JsonNode envelope = objectMapper.readTree(records.getFirst().value());
            assertThat(envelope.get("eventType").asString()).isEqualTo("MEDIA_READY");
            assertThat(envelope.get("correlationId").asString()).isEqualTo(requestCorrelationId);
        }
        assertThat(meterRegistry.get(OutboxMetricsService.METRIC_PUBLISHED).counter().count())
                .isEqualTo(beforePublished + 1.0);
    }

    @Test
    void inspectsExhaustedEventsAndForwardsIdempotentlyToDlqTopicWithoutDiscardingRows() throws Exception {
        UUID aggId = UUID.randomUUID();
        OutboxEvent exhausted = new OutboxEvent();
        exhausted.setEventType("MEDIA_REJECTED");
        exhausted.setAggregateType("MEDIA_ASSET");
        exhausted.setAggregateId(aggId);
        exhausted.setSchemaVersion(1);
        exhausted.setPayload("{\"eventType\":\"MEDIA_REJECTED\",\"mediaAssetId\":\"" + aggId + "\"}");
        exhausted.setCorrelationId("corr-exhausted-88");
        exhausted.setRetryCount(3); // > max-retries=2
        exhausted.setLastError("Broker timeout after retries");
        exhausted.setNextAttemptAt(null);
        exhausted = outboxEventRepository.saveAndFlush(exhausted);
        standaloneOutboxToCleanup.add(exhausted.getId());

        long exhaustedCount = publishStateService.countExhaustedEvents();
        assertThat(exhaustedCount).isGreaterThanOrEqualTo(1L);
        var exhaustedPage = publishStateService.findExhaustedEvents(0, 50);
        UUID targetId = exhausted.getId();
        assertThat(exhaustedPage.getContent())
                .anySatisfy(view -> {
                    assertThat(view.eventId()).isEqualTo(targetId);
                    assertThat(view.correlationId()).isEqualTo("corr-exhausted-88");
                    assertThat(view.dlqForwarded()).isFalse();
                });

        // Exhausted row must NOT be re-published to main topic
        assertThat(publisher.publishPendingBatch()).isZero();

        double beforeDlq = meterRegistry.get(OutboxMetricsService.METRIC_DLQ_FORWARDED).counter().count();
        try (Consumer<String, String> dlqConsumer = createConsumer("obs-dlq-" + UUID.randomUUID())) {
            subscribeAndSeekToEnd(dlqConsumer, DLQ_TOPIC);

            // First DLQ forward succeeds and preserves original OutboxEvent row unpublished
            assertThat(publisher.forwardExhaustedToDlqBatch()).isGreaterThanOrEqualTo(1);
            // Second poll must NOT forward same event again
            assertThat(publisher.forwardExhaustedToDlqBatch()).isZero();

            List<ConsumerRecord<String, String>> dlqRecords = collectRecords(dlqConsumer, 1, Duration.ofSeconds(10));
            assertThat(dlqRecords).hasSize(1);
            JsonNode dlqEnvelope = objectMapper.readTree(dlqRecords.getFirst().value());
            assertThat(dlqEnvelope.get("eventId").asString()).isEqualTo(targetId.toString());
            assertThat(dlqEnvelope.get("correlationId").asString()).isEqualTo("corr-exhausted-88");
            assertThat(dlqEnvelope.get("retryCount").asInt()).isEqualTo(3);
            assertThat(dlqEnvelope.get("failureReason").asString()).isEqualTo("Broker timeout after retries");
        }

        assertThat(meterRegistry.get(OutboxMetricsService.METRIC_DLQ_FORWARDED).counter().count())
                .isEqualTo(beforeDlq + 1.0);

        OutboxEvent preserved = outboxEventRepository.findById(targetId).orElseThrow();
        assertThat(preserved.getPublishedAt()).isNull();
        assertThat(mediaAuditLogRepository.existsByTargetTypeAndTargetIdAndAction(
                OutboxPublishStateService.OUTBOX_EVENT_TARGET_TYPE,
                targetId,
                OutboxPublishStateService.ACTION_DLQ_FORWARDED)).isTrue();
    }

    private void subscribeAndSeekToEnd(Consumer<String, String> consumer, String topic) {
        embeddedKafkaBroker.consumeFromAnEmbeddedTopic(consumer, topic);
        Set<TopicPartition> assigned = consumer.assignment();
        consumer.seekToEnd(assigned);
        for (TopicPartition tp : assigned) {
            consumer.position(tp);
        }
    }

    private Consumer<String, String> createConsumer(String groupId) {
        Map<String, Object> props = new HashMap<>(KafkaTestUtils.consumerProps(embeddedKafkaBroker, groupId, false));
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        DefaultKafkaConsumerFactory<String, String> cf = new DefaultKafkaConsumerFactory<>(
                props,
                new StringDeserializer(),
                new StringDeserializer()
        );
        return cf.createConsumer();
    }

    private List<ConsumerRecord<String, String>> collectRecords(
            Consumer<String, String> consumer,
            int expectedCount,
            Duration timeout
    ) {
        List<ConsumerRecord<String, String>> collected = new ArrayList<>();
        long deadline = System.nanoTime() + timeout.toNanos();
        while (collected.size() < expectedCount && System.nanoTime() < deadline) {
            ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(250));
            for (ConsumerRecord<String, String> record : records) {
                collected.add(record);
            }
        }
        return collected;
    }

    private byte[] createPng(int width, int height) throws Exception {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.MAGENTA);
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }
}
