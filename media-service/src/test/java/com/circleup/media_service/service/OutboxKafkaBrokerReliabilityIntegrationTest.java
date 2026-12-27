package com.circleup.media_service.service;

import com.circleup.media_service.config.OutboxPublisherConfig;
import com.circleup.media_service.config.OutboxPublisherProperties;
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
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;

/**
 * Phase 7.3 real-broker Kafka reliability tests against an in-process KRaft Kafka broker
 * ({@link EmbeddedKafka}) and live PostgreSQL {@code media_db}.
 *
 * <p>Unlike Phase 7.2 mocked {@code KafkaTemplate} tests, {@link OutboxKafkaPublisher} here
 * executes against a real {@link DefaultKafkaProducerFactory} and real Kafka broker sockets,
 * and assertions verify messages consumed back from the broker via a real {@link Consumer}.
 */
@SpringBootTest(properties = {
    "media.processing.scheduler-enabled=false",
    "media.upload.cleanup-enabled=false",
    "media.outbox.publisher.enabled=true",
    "media.outbox.publisher.topic=" + OutboxKafkaBrokerReliabilityIntegrationTest.TOPIC,
    "media.outbox.publisher.batch-size=3",
    "media.outbox.publisher.initial-delay-ms=600000",
    "media.outbox.publisher.send-timeout-ms=5000",
    "media.outbox.publisher.max-retries=3",
    "media.outbox.publisher.initial-backoff-ms=500",
    "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
})
@EmbeddedKafka(
    partitions = 1,
    topics = { OutboxKafkaBrokerReliabilityIntegrationTest.TOPIC }
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OutboxKafkaBrokerReliabilityIntegrationTest {

    static final String TOPIC = "circleup.media.lifecycle.reliability-test";

    @Autowired
    private EmbeddedKafkaBroker embeddedKafkaBroker;

    @Autowired
    private OutboxKafkaPublisher publisher;

    @Autowired
    private OutboxKafkaPublisherScheduler scheduler;

    @Autowired
    private OutboxPublishStateService publishStateService;

    @Autowired
    private OutboxPublisherProperties publisherProperties;

    @Autowired
    private ProducerFactory<Object, Object> kafkaProducerFactory;

    @Autowired
    private OutboxKafkaMessageMapper messageMapper;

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

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    @Qualifier("taskScheduler")
    private TaskScheduler workerTaskScheduler;

    @Autowired
    @Qualifier(OutboxPublisherConfig.OUTBOX_KAFKA_TASK_SCHEDULER)
    private TaskScheduler kafkaTaskScheduler;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

    @MockitoBean
    private MinioStorageService minioStorageService;

    @MockitoBean
    private ClamAvScanService clamAvScanService;

    private final List<String> groupsToCleanup = new ArrayList<>();
    private final List<UUID> standaloneOutboxIdsToCleanup = new ArrayList<>();

    @AfterEach
    void cleanupDatabaseRecords() {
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

        if (!standaloneOutboxIdsToCleanup.isEmpty()) {
            outboxEventRepository.deleteAllById(standaloneOutboxIdsToCleanup);
            standaloneOutboxIdsToCleanup.clear();
        }
    }

    @Test
    void deliversReadyAndRejectedEventsToRealKafkaBrokerWhileIsolatingInternalEvents() throws Exception {
        String groupId = newTestGroup("it-kafka-e2e");
        byte[] png = createPng(320, 240);

        MediaAsset cleanAsset = createCompletedUpload(groupId, "actor-clean", png);

        // Before processing: only MEDIA_UPLOAD_COMPLETED exists; publisher must not touch it.
        assertThat(publisher.publishPendingBatch()).isZero();

        // Process clean asset -> MEDIA_READY
        when(minioStorageService.downloadObject(cleanAsset.getObjectKey()))
                .thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class)))
                .thenReturn(ClamAvScanResult.clean(5));
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/thumbnails/" + cleanAsset.getId()))
                .thenAnswer(inv -> "groups/" + groupId + "/thumbnails/" + cleanAsset.getId() + "/" + UUID.randomUUID());

        assertThat(processingWorker.processPendingBatch()).isEqualTo(1);

        // Process infected asset -> MEDIA_REJECTED
        MediaAsset infectedAsset = createCompletedUpload(groupId, "actor-infected", png);
        when(minioStorageService.downloadObject(infectedAsset.getObjectKey()))
                .thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class)))
                .thenReturn(ClamAvScanResult.infected("Eicar-Test-Signature", 12));

        assertThat(processingWorker.processPendingBatch()).isEqualTo(1);

        // Verify OutboxPublisherConfig safe producer defaults are applied on the real ProducerFactory
        Map<String, Object> activeProducerConfig = kafkaProducerFactory.getConfigurationProperties();
        assertThat(activeProducerConfig.get(ProducerConfig.MAX_BLOCK_MS_CONFIG)).isEqualTo(5000L);
        assertThat(activeProducerConfig.get(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG)).isEqualTo(2500);
        assertThat(activeProducerConfig.get(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG)).isEqualTo(5000);
        assertThat(activeProducerConfig.get(ProducerConfig.ACKS_CONFIG)).isEqualTo("all");
        assertThat(activeProducerConfig.get(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG)).isEqualTo(true);

        try (Consumer<String, String> consumer = createConsumer(embeddedKafkaBroker, "e2e-group-" + UUID.randomUUID())) {
            subscribeAndSeekToEnd(consumer, TOPIC);

            // Publish via actual scheduler entrypoint (batch-size=3 handles both events in one batch)
            scheduler.pollAndPublish();

            List<ConsumerRecord<String, String>> records = collectRecords(consumer, 2, Duration.ofSeconds(10));
            assertThat(records).hasSize(2);

            Map<String, JsonNode> byAssetId = new HashMap<>();
            for (ConsumerRecord<String, String> record : records) {
                assertThat(record.topic()).isEqualTo(TOPIC);
                JsonNode envelope = objectMapper.readTree(record.value());
                assertThat(record.key()).isEqualTo(envelope.get("aggregateId").asString());
                assertThat(envelope.get("eventId").asString()).isNotBlank();
                assertThat(envelope.get("schemaVersion").asInt()).isEqualTo(1);
                assertThat(envelope.get("aggregateType").asString()).isEqualTo("MEDIA_ASSET");
                assertThat(envelope.get("occurredAt").asString()).isNotBlank();
                assertThat(envelope.has("payload")).isTrue();
                assertThat(envelope.get("payload").isObject()).isTrue();
                byAssetId.put(record.key(), envelope);
            }

            JsonNode readyEnvelope = byAssetId.get(cleanAsset.getId().toString());
            assertThat(readyEnvelope).isNotNull();
            assertThat(readyEnvelope.get("eventType").asString()).isEqualTo("MEDIA_READY");
            assertThat(readyEnvelope.get("payload").get("groupId").asString()).isEqualTo(groupId);

            JsonNode rejectedEnvelope = byAssetId.get(infectedAsset.getId().toString());
            assertThat(rejectedEnvelope).isNotNull();
            assertThat(rejectedEnvelope.get("eventType").asString()).isEqualTo("MEDIA_REJECTED");
            assertThat(rejectedEnvelope.get("payload").get("groupId").asString()).isEqualTo(groupId);

            // Polling again produces zero duplicates on the real broker
            assertThat(publisher.publishPendingBatch()).isZero();
            ConsumerRecords<String, String> extra = KafkaTestUtils.getRecords(consumer, Duration.ofMillis(500));
            assertThat(extra.count()).isZero();
        }

        // Verify both assets' outbox rows are published cleanly in PostgreSQL
        for (UUID assetId : List.of(cleanAsset.getId(), infectedAsset.getId())) {
            List<OutboxEvent> events = outboxEventRepository
                    .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("MEDIA_ASSET", assetId);
            assertThat(events).hasSize(2);
            assertThat(events).allSatisfy(evt -> {
                assertThat(evt.getPublishedAt()).isNotNull();
                assertThat(evt.getClaimToken()).isNull();
                assertThat(evt.getLockedUntil()).isNull();
            });
        }
    }

    @Test
    void concurrentPublishersDeliverRealBrokerMessagesExactlyOnceAcrossWorkerThreads() throws Exception {
        int externalCount = 8;
        Set<UUID> expectedExternalEventIds = new HashSet<>();
        for (int i = 0; i < externalCount; i++) {
            String eventType = (i % 2 == 0) ? "MEDIA_READY" : "MEDIA_REJECTED";
            OutboxEvent evt = persistStandaloneOutbox(eventType, UUID.randomUUID());
            expectedExternalEventIds.add(evt.getId());
        }
        OutboxEvent internal1 = persistStandaloneOutbox("MEDIA_UPLOAD_COMPLETED", UUID.randomUUID());
        OutboxEvent internal2 = persistStandaloneOutbox("MEDIA_UPLOAD_COMPLETED", UUID.randomUUID());

        try (Consumer<String, String> consumer = createConsumer(embeddedKafkaBroker, "conc-group-" + UUID.randomUUID())) {
            subscribeAndSeekToEnd(consumer, TOPIC);

            int threads = 4;
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger totalClaimedAndProcessed = new AtomicInteger();
            List<Future<?>> futures = new ArrayList<>();
            try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
                for (int t = 0; t < threads; t++) {
                    futures.add(executor.submit(() -> {
                        ready.countDown();
                        start.await();
                        int batch;
                        do {
                            batch = publisher.publishPendingBatch();
                            totalClaimedAndProcessed.addAndGet(batch);
                        } while (batch > 0);
                        return null;
                    }));
                }
                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
                start.countDown();
                for (Future<?> f : futures) {
                    f.get(30, TimeUnit.SECONDS);
                }
            }

            assertThat(totalClaimedAndProcessed.get()).isEqualTo(externalCount);

            List<ConsumerRecord<String, String>> records =
                    collectRecords(consumer, externalCount, Duration.ofSeconds(10));
            Set<UUID> deliveredEventIds = new HashSet<>();
            for (ConsumerRecord<String, String> record : records) {
                JsonNode envelope = objectMapper.readTree(record.value());
                assertThat(envelope.get("eventType").asString()).isIn("MEDIA_READY", "MEDIA_REJECTED");
                deliveredEventIds.add(UUID.fromString(envelope.get("eventId").asString()));
            }
            assertThat(deliveredEventIds).containsExactlyInAnyOrderElementsOf(expectedExternalEventIds);

            // Confirm no duplicate messages remain on topic
            ConsumerRecords<String, String> extra = KafkaTestUtils.getRecords(consumer, Duration.ofMillis(500));
            assertThat(extra.count()).isZero();
        }

        // Verify DB states: all 8 external events published, both internal events untouched
        for (UUID id : expectedExternalEventIds) {
            OutboxEvent row = outboxEventRepository.findById(id).orElseThrow();
            assertThat(row.getPublishedAt()).isNotNull();
            assertThat(row.getClaimToken()).isNull();
        }
        assertThat(outboxEventRepository.findById(internal1.getId()).orElseThrow().getPublishedAt()).isNull();
        assertThat(outboxEventRepository.findById(internal2.getId()).orElseThrow().getPublishedAt()).isNull();
    }

    @Test
    void handlesLiveBrokerCrashOutageBackoffExhaustionAndRecoveryWithRealKafkaProducers() throws Exception {
        // Phase A: Live broker connects, publishes event #1, then crashes mid-flight -> event #2 fails safely
        String crashTopic = "circleup.media.lifecycle.crash-" + UUID.randomUUID();
        EmbeddedKafkaKraftBroker ephemeralBroker = new EmbeddedKafkaKraftBroker(1, 1, crashTopic);
        ephemeralBroker.afterPropertiesSet();

        OutboxPublisherProperties crashProps = new OutboxPublisherProperties();
        crashProps.setEnabled(true);
        crashProps.setTopic(crashTopic);
        crashProps.setBatchSize(publisherProperties.getBatchSize());
        crashProps.setClaimLeaseSeconds(publisherProperties.getClaimLeaseSeconds());
        crashProps.setSendTimeoutMs(1500L);
        crashProps.setMaxRetries(publisherProperties.getMaxRetries());
        crashProps.setInitialBackoffMs(publisherProperties.getInitialBackoffMs());
        crashProps.setMaxBackoffMs(publisherProperties.getMaxBackoffMs());

        DefaultKafkaProducerFactory<Object, Object> warmFactory =
                new DefaultKafkaProducerFactory<>(boundedProducerProps(ephemeralBroker.getBrokersAsString()));
        try {
            KafkaTemplate<Object, Object> warmTemplate = new KafkaTemplate<>(warmFactory);
            OutboxKafkaPublisher warmPublisher = new OutboxKafkaPublisher(
                    publishStateService, messageMapper, warmTemplate, crashProps);

            OutboxEvent deliveredBeforeCrash = persistStandaloneOutbox("MEDIA_READY", UUID.randomUUID());
            assertThat(warmPublisher.publishPendingBatch()).isEqualTo(1);
            assertThat(outboxEventRepository.findById(deliveredBeforeCrash.getId()).orElseThrow().getPublishedAt())
                    .isNotNull();

            // Crash/stop the live broker while the producer already has active metadata/connections
            ephemeralBroker.destroy();

            OutboxEvent failedDuringOutage = persistStandaloneOutbox("MEDIA_READY", UUID.randomUUID());
            OutboxEvent skippedDuringOutage = persistStandaloneOutbox("MEDIA_REJECTED", UUID.randomUUID());
            long startedMs = System.currentTimeMillis();
            // Batch fast-fails after event #1 times out and cleanly releases event #2 without incrementing retryCount
            assertThat(warmPublisher.publishPendingBatch()).isEqualTo(1);
            long elapsedMs = System.currentTimeMillis() - startedMs;
            assertThat(elapsedMs).isLessThan(10_000L);

            OutboxEvent firstFound = outboxEventRepository.findById(failedDuringOutage.getId()).orElseThrow();
            OutboxEvent secondFound = outboxEventRepository.findById(skippedDuringOutage.getId()).orElseThrow();
            OutboxEvent afterOutage = firstFound.getRetryCount() == 1 ? firstFound : secondFound;
            OutboxEvent afterReleased = firstFound.getRetryCount() == 1 ? secondFound : firstFound;
            assertThat(afterOutage.getPublishedAt()).isNull();
            assertThat(afterOutage.getRetryCount()).isEqualTo(1);
            assertThat(afterOutage.getClaimToken()).isNull();
            assertThat(afterOutage.getLockedUntil()).isNull();
            assertThat(afterOutage.getLastError()).isNotBlank();
            assertThat(afterOutage.getNextAttemptAt()).isAfter(Instant.now());

            assertThat(afterReleased.getPublishedAt()).isNull();
            assertThat(afterReleased.getRetryCount()).isZero();
            assertThat(afterReleased.getClaimToken()).isNull();
            assertThat(afterReleased.getLockedUntil()).isNull();

            // Prevent released second item from interfering with Phase B recovery check on afterOutage
            outboxEventRepository.deleteById(afterReleased.getId());
            standaloneOutboxIdsToCleanup.remove(afterReleased.getId());

            // Immediate poll respects exponential backoff window and skips
            assertThat(warmPublisher.publishPendingBatch()).isZero();

            // Phase B: Once backoff elapses and a healthy broker is reachable, the failed event recovers & delivers
            try (Consumer<String, String> consumer =
                         createConsumer(embeddedKafkaBroker, "recovery-group-" + UUID.randomUUID())) {
                subscribeAndSeekToEnd(consumer, TOPIC);

                afterOutage.setNextAttemptAt(Instant.now().minusSeconds(1));
                outboxEventRepository.saveAndFlush(afterOutage);

                assertThat(publisher.publishPendingBatch()).isEqualTo(1);

                OutboxEvent afterRecovery = outboxEventRepository.findById(failedDuringOutage.getId()).orElseThrow();
                assertThat(afterRecovery.getPublishedAt()).isNotNull();
                assertThat(afterRecovery.getClaimToken()).isNull();
                assertThat(afterRecovery.getLockedUntil()).isNull();
                assertThat(afterRecovery.getLastError()).isNull();
                assertThat(afterRecovery.getRetryCount()).isEqualTo(1);

                List<ConsumerRecord<String, String>> records = collectRecords(consumer, 1, Duration.ofSeconds(10));
                assertThat(records).hasSize(1);
                JsonNode envelope = objectMapper.readTree(records.getFirst().value());
                assertThat(envelope.get("eventId").asString()).isEqualTo(failedDuringOutage.getId().toString());
                assertThat(envelope.get("eventType").asString()).isEqualTo("MEDIA_READY");
            }
        } finally {
            warmFactory.destroy();
            ephemeralBroker.destroy();
        }

        // Phase C: Unreachable port exhausts retry budget cleanly without falsely marking publishedAt
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        DefaultKafkaProducerFactory<Object, Object> closedFactory =
                new DefaultKafkaProducerFactory<>(boundedProducerProps("127.0.0.1:" + closedPort));
        try {
            KafkaTemplate<Object, Object> closedTemplate = new KafkaTemplate<>(closedFactory);
            OutboxPublisherProperties closedProps = new OutboxPublisherProperties();
            closedProps.setEnabled(true);
            closedProps.setTopic(TOPIC);
            closedProps.setBatchSize(publisherProperties.getBatchSize());
            closedProps.setClaimLeaseSeconds(publisherProperties.getClaimLeaseSeconds());
            closedProps.setSendTimeoutMs(1500L);
            closedProps.setMaxRetries(publisherProperties.getMaxRetries());
            closedProps.setInitialBackoffMs(publisherProperties.getInitialBackoffMs());
            closedProps.setMaxBackoffMs(publisherProperties.getMaxBackoffMs());

            OutboxKafkaPublisher closedPublisher = new OutboxKafkaPublisher(
                    publishStateService, messageMapper, closedTemplate, closedProps);

            OutboxEvent exhaustedEvent = persistStandaloneOutbox("MEDIA_REJECTED", UUID.randomUUID());
            for (int attempt = 0; attempt <= closedProps.getMaxRetries(); attempt++) {
                OutboxEvent row = outboxEventRepository.findById(exhaustedEvent.getId()).orElseThrow();
                row.setNextAttemptAt(Instant.now().minusSeconds(1));
                outboxEventRepository.saveAndFlush(row);
                assertThat(closedPublisher.publishPendingBatch()).isEqualTo(1);
            }

            OutboxEvent finalExhausted = outboxEventRepository.findById(exhaustedEvent.getId()).orElseThrow();
            assertThat(finalExhausted.getPublishedAt()).isNull();
            assertThat(finalExhausted.getRetryCount()).isEqualTo(closedProps.getMaxRetries() + 1);
            assertThat(finalExhausted.getNextAttemptAt()).isNull();
            assertThat(finalExhausted.getClaimToken()).isNull();
            assertThat(finalExhausted.getLastError()).isNotBlank();

            assertThat(closedPublisher.publishPendingBatch()).isZero();
        } finally {
            closedFactory.destroy();
        }
    }

    private Map<String, Object> boundedProducerProps(String bootstrapServers) {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, 1000);
        props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 1000);
        props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 1500);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        return props;
    }

    @Test
    void isolatesKafkaSchedulerFromMediaProcessingAndCleanupSchedulers() throws Exception {
        assertThat(kafkaTaskScheduler).isNotSameAs(workerTaskScheduler);
        assertThat(((ThreadPoolTaskScheduler) kafkaTaskScheduler).getThreadNamePrefix())
                .isEqualTo("outbox-kafka-scheduler-");
        assertThat(((ThreadPoolTaskScheduler) workerTaskScheduler).getThreadNamePrefix())
                .isEqualTo("media-worker-scheduler-");

        CountDownLatch kafkaStalledStarted = new CountDownLatch(1);
        CountDownLatch releaseKafkaStall = new CountDownLatch(1);
        CountDownLatch workerRan = new CountDownLatch(1);
        AtomicInteger workerSuccess = new AtomicInteger();

        kafkaTaskScheduler.schedule(() -> {
            assertThat(Thread.currentThread().getName()).startsWith("outbox-kafka-scheduler-");
            kafkaStalledStarted.countDown();
            try {
                releaseKafkaStall.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }, Instant.now());

        assertThat(kafkaStalledStarted.await(5, TimeUnit.SECONDS)).isTrue();

        // While the Kafka scheduler's sole thread is blocked, core media worker scheduling runs unblocked
        workerTaskScheduler.schedule(() -> {
            assertThat(Thread.currentThread().getName()).startsWith("media-worker-scheduler-");
            workerSuccess.incrementAndGet();
            workerRan.countDown();
        }, Instant.now());

        assertThat(workerRan.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(workerSuccess.get()).isEqualTo(1);
        releaseKafkaStall.countDown();
    }

    @Test
    void deliversMediaDeletedEventToRealEmbeddedKafkaBrokerWithExpectedEnvelope() throws Exception {
        String groupId = newTestGroup("it-kafka-del");
        byte[] png = createPng(320, 240);
        MediaAsset asset = createCompletedUpload(groupId, "actor-kdel", png);

        when(minioStorageService.downloadObject(asset.getObjectKey()))
                .thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class)))
                .thenReturn(ClamAvScanResult.clean(4));
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/thumbnails/" + asset.getId()))
                .thenAnswer(inv -> "groups/" + groupId + "/thumbnails/" + asset.getId() + "/" + UUID.randomUUID());
        assertThat(processingWorker.processPendingBatch()).isEqualTo(1);

        // Drain MEDIA_READY first so consumer only observes MEDIA_DELETED
        assertThat(publisher.publishPendingBatch()).isEqualTo(1);

        doNothing().when(groupAuthorizationClient).verifyWritePermission(groupId, "actor-kdel");
        mediaManagementService.deleteMedia(asset.getId(), "actor-kdel");

        try (Consumer<String, String> consumer = createConsumer(embeddedKafkaBroker, "del-group-" + UUID.randomUUID())) {
            subscribeAndSeekToEnd(consumer, TOPIC);

            scheduler.pollAndPublish();

            List<ConsumerRecord<String, String>> records = collectRecords(consumer, 1, Duration.ofSeconds(10));
            assertThat(records).hasSize(1);
            ConsumerRecord<String, String> record = records.getFirst();
            assertThat(record.key()).isEqualTo(asset.getId().toString());
            assertThat(record.value()).doesNotContain(asset.getObjectKey()).doesNotContain("circleup-media");

            JsonNode envelope = objectMapper.readTree(record.value());
            assertThat(envelope.get("eventId").asString()).isNotBlank();
            assertThat(envelope.get("eventType").asString()).isEqualTo("MEDIA_DELETED");
            assertThat(envelope.get("schemaVersion").asInt()).isEqualTo(1);
            assertThat(envelope.get("occurredAt").asString()).isNotBlank();
            assertThat(envelope.get("aggregateType").asString()).isEqualTo("MEDIA_ASSET");
            assertThat(envelope.get("aggregateId").asString()).isEqualTo(asset.getId().toString());
            assertThat(envelope.get("correlationId").asString()).isNotBlank();

            JsonNode payload = envelope.get("payload");
            assertThat(payload.get("mediaAssetId").asString()).isEqualTo(asset.getId().toString());
            assertThat(payload.get("groupId").asString()).isEqualTo(groupId);
            assertThat(payload.get("uploadedBy").asString()).isEqualTo("actor-kdel");
            assertThat(payload.get("status").asString()).isEqualTo("DELETED");
            assertThat(payload.get("sizeBytes").asLong()).isEqualTo(png.length);
            assertThat(payload.get("reason").asString()).isEqualTo("Deleted by uploader");

            assertThat(publisher.publishPendingBatch()).isZero();
            assertThat(KafkaTestUtils.getRecords(consumer, Duration.ofMillis(500)).count()).isZero();
        }
    }

    private void subscribeAndSeekToEnd(Consumer<String, String> consumer, String topic) {
        embeddedKafkaBroker.consumeFromAnEmbeddedTopic(consumer, topic);
        Set<TopicPartition> assigned = consumer.assignment();
        consumer.seekToEnd(assigned);
        for (TopicPartition tp : assigned) {
            consumer.position(tp);
        }
    }

    private Consumer<String, String> createConsumer(EmbeddedKafkaBroker broker, String groupId) {
        Map<String, Object> props = new HashMap<>(KafkaTestUtils.consumerProps(broker, groupId, false));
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

    private OutboxEvent persistStandaloneOutbox(String eventType, UUID aggregateId) {
        OutboxEvent evt = new OutboxEvent();
        evt.setEventType(eventType);
        evt.setAggregateType("MEDIA_ASSET");
        evt.setAggregateId(aggregateId);
        evt.setSchemaVersion(1);
        evt.setPayload("{\"eventType\":\"" + eventType + "\",\"mediaAssetId\":\"" + aggregateId + "\"}");
        evt.setRetryCount(0);
        evt.setNextAttemptAt(Instant.now().minusSeconds(1));
        OutboxEvent saved = outboxEventRepository.saveAndFlush(evt);
        standaloneOutboxIdsToCleanup.add(saved.getId());
        return saved;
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
                groupId, actor, new CreateUploadIntentRequest("kafka-rel.png", "image/png", (long) png.length, null));

        when(minioStorageService.statObject(key))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(png.length, "image/png", "\"e\"", null));
        uploadCompletionService.completeUpload(intent.mediaAssetId(), actor, null);
        return mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
    }

    private byte[] createPng(int width, int height) throws Exception {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.GREEN);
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
