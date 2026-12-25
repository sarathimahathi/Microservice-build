package com.circleup.media_service.service;

import com.circleup.media_service.config.OutboxHealthIndicator;
import com.circleup.media_service.config.OutboxPublisherConfig;
import com.circleup.media_service.config.OutboxPublisherProperties;
import com.circleup.media_service.entity.OutboxEvent;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.service.OutboxPublishStateService.ClaimedOutboxEvent;
import com.circleup.media_service.service.OutboxPublishStateService.MarkPublishedOutcome;
import com.circleup.media_service.service.OutboxPublishStateService.PublishFailureOutcome;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxKafkaPublisherTest {

    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Mock
    private MediaAuditLogRepository mediaAuditLogRepository;

    @Mock
    private KafkaTemplate<Object, Object> kafkaTemplate;

    private OutboxPublisherProperties properties;
    private OutboxPublishStateService stateService;
    private OutboxKafkaMessageMapper messageMapper;
    private SimpleMeterRegistry meterRegistry;
    private OutboxMetricsService metricsService;
    private OutboxKafkaPublisher publisher;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        properties = new OutboxPublisherProperties();
        properties.setEnabled(true);
        properties.setTopic("circleup.media.lifecycle.test");
        properties.setBatchSize(5);
        properties.setMaxRetries(3);
        properties.setInitialBackoffMs(2000L);
        properties.setMaxBackoffMs(10_000L);
        properties.setSendTimeoutMs(500L);
        properties.setClaimLeaseSeconds(60L);

        stateService = new OutboxPublishStateService(
                outboxEventRepository,
                mediaAuditLogRepository,
                objectMapper,
                properties,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        messageMapper = new OutboxKafkaMessageMapper(objectMapper);
        meterRegistry = new SimpleMeterRegistry();
        metricsService = new OutboxMetricsService(meterRegistry, outboxEventRepository, properties);
        publisher = new OutboxKafkaPublisher(stateService, messageMapper, kafkaTemplate, properties, metricsService);
    }

    @Test
    void claimsOnlyExternalLifecycleEventsWrapsEnvelopeAndMarksPublished() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        OutboxEvent readyEvent = buildEvent(eventId, "MEDIA_READY", mediaId,
                "{\"eventType\":\"MEDIA_READY\",\"mediaAssetId\":\"" + mediaId + "\",\"occurredAt\":\"2026-12-24T11:59:59Z\"}");

        when(outboxEventRepository.findClaimableExternalEventsForUpdate(
                OutboxPublishStateService.EXTERNAL_LIFECYCLE_EVENT_TYPES, 3, NOW, 5))
                .thenReturn(List.of(readyEvent));
        when(outboxEventRepository.findByIdForUpdate(eventId)).thenReturn(Optional.of(readyEvent));

        CompletableFuture<SendResult<Object, Object>> okFuture = CompletableFuture.completedFuture(mock(SendResult.class));
        when(kafkaTemplate.send(eq("circleup.media.lifecycle.test"), eq(mediaId.toString()), anyString()))
                .thenReturn(okFuture);

        int count = publisher.publishPendingBatch();
        assertThat(count).isEqualTo(1);
        assertThat(readyEvent.getPublishedAt()).isEqualTo(NOW);
        assertThat(readyEvent.getClaimToken()).isNull();
        assertThat(readyEvent.getLockedUntil()).isNull();

        var valueCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq("circleup.media.lifecycle.test"), eq(mediaId.toString()), valueCaptor.capture());
        JsonNode envelope = objectMapper.readTree(valueCaptor.getValue());
        assertThat(envelope.get("eventId").asString()).isEqualTo(eventId.toString());
        assertThat(envelope.get("eventType").asString()).isEqualTo("MEDIA_READY");
        assertThat(envelope.get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(envelope.get("aggregateId").asString()).isEqualTo(mediaId.toString());
        assertThat(envelope.get("occurredAt").asString()).isEqualTo("2026-12-24T11:59:59Z");
        assertThat(envelope.get("payload").get("mediaAssetId").asString()).isEqualTo(mediaId.toString());
    }

    @Test
    void schedulesBoundedExponentialBackoffAndHaltsAfterMaxRetriesWithoutMarkingPublished() {
        UUID eventId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        OutboxEvent event = buildEvent(eventId, "MEDIA_REJECTED", mediaId, "{\"eventType\":\"MEDIA_REJECTED\"}");

        when(outboxEventRepository.findByIdForUpdate(eventId)).thenReturn(Optional.of(event));

        // Attempt 1 -> 2000ms
        UUID token1 = UUID.randomUUID();
        event.setClaimToken(token1);
        assertThat(stateService.markPublishFailed(eventId, token1, "Timeout"))
                .isEqualTo(PublishFailureOutcome.RETRY_SCHEDULED);
        assertThat(event.getRetryCount()).isEqualTo(1);
        assertThat(event.getNextAttemptAt()).isEqualTo(NOW.plusMillis(2000));
        assertThat(event.getPublishedAt()).isNull();

        // Attempt 2 -> 4000ms
        UUID token2 = UUID.randomUUID();
        event.setClaimToken(token2);
        assertThat(stateService.markPublishFailed(eventId, token2, "Timeout"))
                .isEqualTo(PublishFailureOutcome.RETRY_SCHEDULED);
        assertThat(event.getRetryCount()).isEqualTo(2);
        assertThat(event.getNextAttemptAt()).isEqualTo(NOW.plusMillis(4000));

        // Attempt 3 -> 8000ms (still <= maxRetries=3)
        UUID token3 = UUID.randomUUID();
        event.setClaimToken(token3);
        assertThat(stateService.markPublishFailed(eventId, token3, "Timeout"))
                .isEqualTo(PublishFailureOutcome.RETRY_SCHEDULED);
        assertThat(event.getRetryCount()).isEqualTo(3);
        assertThat(event.getNextAttemptAt()).isEqualTo(NOW.plusMillis(8000));

        // Attempt 4 -> exhausted (> maxRetries=3), stays unpublished!
        UUID token4 = UUID.randomUUID();
        event.setClaimToken(token4);
        assertThat(stateService.markPublishFailed(eventId, token4, "Broker down"))
                .isEqualTo(PublishFailureOutcome.RETRIES_EXHAUSTED);
        assertThat(event.getRetryCount()).isEqualTo(4);
        assertThat(event.getNextAttemptAt()).isNull();
        assertThat(event.getPublishedAt()).isNull();
        assertThat(event.getLastError()).isEqualTo("Broker down");
    }

    @Test
    void handlesBrokerTimeoutSerializationFailureStaleClaimAndDbMarkFailureSafely() {
        UUID eventId1 = UUID.randomUUID();
        UUID mediaId1 = UUID.randomUUID();
        OutboxEvent timeoutEvent = buildEvent(eventId1, "MEDIA_READY", mediaId1, "{\"eventType\":\"MEDIA_READY\"}");

        UUID eventId2 = UUID.randomUUID();
        UUID mediaId2 = UUID.randomUUID();
        OutboxEvent corruptEvent = buildEvent(eventId2, "MEDIA_REJECTED", mediaId2, "{not-valid-json");

        UUID eventIdQueued = UUID.randomUUID();
        UUID mediaIdQueued = UUID.randomUUID();
        OutboxEvent queuedAfterTimeout = buildEvent(
                eventIdQueued, "MEDIA_READY", mediaIdQueued, "{\"eventType\":\"MEDIA_READY\"}");

        when(outboxEventRepository.findClaimableExternalEventsForUpdate(
                OutboxPublishStateService.EXTERNAL_LIFECYCLE_EVENT_TYPES, 3, NOW, 5))
                .thenReturn(List.of(corruptEvent, timeoutEvent, queuedAfterTimeout));
        when(outboxEventRepository.findByIdForUpdate(eventId2)).thenReturn(Optional.of(corruptEvent));
        when(outboxEventRepository.findByIdForUpdate(eventId1)).thenReturn(Optional.of(timeoutEvent));
        when(outboxEventRepository.findByIdForUpdate(eventIdQueued)).thenReturn(Optional.of(queuedAfterTimeout));

        CompletableFuture<SendResult<Object, Object>> failedFuture = new CompletableFuture<>();
        failedFuture.completeExceptionally(new TimeoutException("Ack timeout"));
        when(kafkaTemplate.send(eq("circleup.media.lifecycle.test"), eq(mediaId1.toString()), anyString()))
                .thenReturn(failedFuture);

        // corruptEvent fails serialization & continues; timeoutEvent triggers fast-fail & releases queuedAfterTimeout
        assertThat(publisher.publishPendingBatch()).isEqualTo(2);

        assertThat(corruptEvent.getPublishedAt()).isNull();
        assertThat(corruptEvent.getRetryCount()).isEqualTo(1);
        assertThat(corruptEvent.getLastError()).contains("serialize");

        assertThat(timeoutEvent.getPublishedAt()).isNull();
        assertThat(timeoutEvent.getRetryCount()).isEqualTo(1);
        assertThat(timeoutEvent.getLastError()).contains("TimeoutException");

        assertThat(queuedAfterTimeout.getPublishedAt()).isNull();
        assertThat(queuedAfterTimeout.getRetryCount()).isZero();
        assertThat(queuedAfterTimeout.getClaimToken()).isNull();
        assertThat(queuedAfterTimeout.getLockedUntil()).isNull();
        verify(kafkaTemplate, never()).send(eq("circleup.media.lifecycle.test"), eq(mediaIdQueued.toString()), anyString());

        // Stale claim token cannot mark published or failed
        UUID activeToken = UUID.randomUUID();
        UUID staleToken = UUID.randomUUID();
        timeoutEvent.setClaimToken(activeToken);
        assertThat(stateService.markPublished(eventId1, staleToken))
                .isEqualTo(MarkPublishedOutcome.STALE_OR_NOT_FOUND);
        assertThat(stateService.markPublishFailed(eventId1, staleToken, "stale"))
                .isEqualTo(PublishFailureOutcome.STALE_OR_NOT_FOUND);
        assertThat(timeoutEvent.getClaimToken()).isEqualTo(activeToken);
        assertThat(timeoutEvent.getPublishedAt()).isNull();

        // DB failure when marking published after broker ACK leaves publishedAt=null for safe at-least-once retry
        OutboxPublishStateService mockStateService = mock(OutboxPublishStateService.class);
        OutboxKafkaPublisher resilientPublisher = new OutboxKafkaPublisher(
                mockStateService, messageMapper, kafkaTemplate, properties);
        UUID eventId3 = UUID.randomUUID();
        UUID claim3 = UUID.randomUUID();
        ClaimedOutboxEvent claimed3 = new ClaimedOutboxEvent(
                eventId3, claim3, "MEDIA_READY", "MEDIA_ASSET", mediaId1, 1,
                "{\"eventType\":\"MEDIA_READY\"}", null, NOW);
        when(mockStateService.claimPublishBatch()).thenReturn(List.of(claimed3));
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
        when(mockStateService.markPublished(eventId3, claim3))
                .thenThrow(new DataAccessResourceFailureException("DB hiccup"));

        assertThat(resilientPublisher.publishPendingBatch()).isEqualTo(1);
        verify(mockStateService, never()).markPublishFailed(any(), any(), any());
    }

    @Test
    void stopsBatchAtLeaseSafetyCutoffAndReleasesRemainingClaimsWithoutRetrying() {
        OutboxPublisherProperties tightProps = new OutboxPublisherProperties();
        tightProps.setEnabled(true);
        tightProps.setTopic("circleup.media.lifecycle.test");
        tightProps.setBatchSize(3);
        tightProps.setSendTimeoutMs(2000L);
        tightProps.setClaimLeaseSeconds(3L); // reserve = 2000 + 2000 = 4000ms >= 3000ms -> cuts off after item 1

        OutboxPublishStateService tightStateService = new OutboxPublishStateService(
                outboxEventRepository,
                tightProps,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        OutboxKafkaPublisher tightPublisher = new OutboxKafkaPublisher(
                tightStateService, messageMapper, kafkaTemplate, tightProps);

        UUID media1 = UUID.randomUUID();
        UUID media2 = UUID.randomUUID();
        OutboxEvent evt1 = buildEvent(UUID.randomUUID(), "MEDIA_READY", media1, "{\"eventType\":\"MEDIA_READY\"}");
        OutboxEvent evt2 = buildEvent(UUID.randomUUID(), "MEDIA_READY", media2, "{\"eventType\":\"MEDIA_READY\"}");

        when(outboxEventRepository.findClaimableExternalEventsForUpdate(
                OutboxPublishStateService.EXTERNAL_LIFECYCLE_EVENT_TYPES, 5, NOW, 3))
                .thenReturn(List.of(evt1, evt2));
        when(outboxEventRepository.findByIdForUpdate(evt1.getId())).thenReturn(Optional.of(evt1));
        when(outboxEventRepository.findByIdForUpdate(evt2.getId())).thenReturn(Optional.of(evt2));
        when(kafkaTemplate.send(eq("circleup.media.lifecycle.test"), eq(media1.toString()), anyString()))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        assertThat(tightPublisher.publishPendingBatch()).isEqualTo(1);
        assertThat(evt1.getPublishedAt()).isEqualTo(NOW);
        assertThat(evt2.getPublishedAt()).isNull();
        assertThat(evt2.getRetryCount()).isZero();
        assertThat(evt2.getClaimToken()).isNull();
        assertThat(evt2.getLockedUntil()).isNull();
        verify(kafkaTemplate, never()).send(eq("circleup.media.lifecycle.test"), eq(media2.toString()), anyString());
    }

    @Test
    void failsFastOnStartupWhenEnabledWithoutBootstrapServersOrTopicOrUnsafeLeaseBudget() {
        new ApplicationContextRunner()
                .withUserConfiguration(OutboxPublisherConfig.class)
                .withPropertyValues("media.outbox.publisher.enabled=true")
                .run(ctx -> assertThat(ctx).hasFailed());

        new ApplicationContextRunner()
                .withUserConfiguration(OutboxPublisherConfig.class)
                .withPropertyValues(
                        "media.outbox.publisher.enabled=true",
                        "spring.kafka.bootstrap-servers=broker:9092"
                )
                .run(ctx -> assertThat(ctx).hasFailed());

        new ApplicationContextRunner()
                .withUserConfiguration(OutboxPublisherConfig.class)
                .withPropertyValues(
                        "media.outbox.publisher.enabled=true",
                        "spring.kafka.bootstrap-servers=broker:9092",
                        "media.outbox.publisher.topic=circleup.media.lifecycle.test",
                        "media.outbox.publisher.batch-size=10",
                        "media.outbox.publisher.send-timeout-ms=5000",
                        "media.outbox.publisher.claim-lease-seconds=20"
                )
                .run(ctx -> assertThat(ctx).hasFailed());

        new ApplicationContextRunner()
                .withUserConfiguration(OutboxPublisherConfig.class)
                .withPropertyValues(
                        "media.outbox.publisher.enabled=true",
                        "spring.kafka.bootstrap-servers=broker:9092",
                        "media.outbox.publisher.topic=circleup.media.lifecycle.test",
                        "media.outbox.publisher.batch-size=10",
                        "media.outbox.publisher.send-timeout-ms=5000",
                        "media.outbox.publisher.claim-lease-seconds=120"
                )
                .run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void recordsPublishedFailedAndExhaustedMetricsWithoutDoubleCountingAndWorksWhenDisabled() {
        // Published metric increment
        UUID pubId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        OutboxEvent readyEvent = buildEvent(pubId, "MEDIA_READY", mediaId, "{\"eventType\":\"MEDIA_READY\"}");
        when(outboxEventRepository.findClaimableExternalEventsForUpdate(
                OutboxPublishStateService.EXTERNAL_LIFECYCLE_EVENT_TYPES, 3, NOW, 5))
                .thenReturn(List.of(readyEvent));
        when(outboxEventRepository.findByIdForUpdate(pubId)).thenReturn(Optional.of(readyEvent));
        when(kafkaTemplate.send(eq("circleup.media.lifecycle.test"), eq(mediaId.toString()), anyString()))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        assertThat(publisher.publishPendingBatch()).isEqualTo(1);
        assertThat(meterRegistry.get(OutboxMetricsService.METRIC_PUBLISHED).counter().count()).isEqualTo(1.0);

        // Retryable failure -> failed=1, exhausted=0; Retry #4 (> maxRetries=3) -> failed=2, exhausted=1
        UUID failId = UUID.randomUUID();
        OutboxEvent failingEvent = buildEvent(failId, "MEDIA_REJECTED", mediaId, "{\"eventType\":\"MEDIA_REJECTED\"}");
        failingEvent.setRetryCount(2);
        when(outboxEventRepository.findClaimableExternalEventsForUpdate(
                OutboxPublishStateService.EXTERNAL_LIFECYCLE_EVENT_TYPES, 3, NOW, 5))
                .thenReturn(List.of(failingEvent));
        when(outboxEventRepository.findByIdForUpdate(failId)).thenReturn(Optional.of(failingEvent));

        CompletableFuture<SendResult<Object, Object>> failedFuture = new CompletableFuture<>();
        failedFuture.completeExceptionally(new TimeoutException("Broker down"));
        when(kafkaTemplate.send(eq("circleup.media.lifecycle.test"), eq(mediaId.toString()), anyString()))
                .thenReturn(failedFuture);

        assertThat(publisher.publishPendingBatch()).isEqualTo(1);
        assertThat(meterRegistry.get(OutboxMetricsService.METRIC_FAILED).counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get(OutboxMetricsService.METRIC_EXHAUSTED).counter().count()).isEqualTo(0.0);

        assertThat(publisher.publishPendingBatch()).isEqualTo(1);
        assertThat(meterRegistry.get(OutboxMetricsService.METRIC_FAILED).counter().count()).isEqualTo(2.0);
        assertThat(meterRegistry.get(OutboxMetricsService.METRIC_EXHAUSTED).counter().count()).isEqualTo(1.0);

        // Disabled publisher still exposes gauges and health details cleanly
        OutboxPublisherProperties disabledProps = new OutboxPublisherProperties();
        assertThat(disabledProps.isDlqEnabled()).isFalse();
        when(outboxEventRepository.countPendingExternalEvents(
                OutboxPublishStateService.EXTERNAL_LIFECYCLE_EVENT_TYPES, 5)).thenReturn(2L);
        when(outboxEventRepository.countExhaustedExternalEvents(
                OutboxPublishStateService.EXTERNAL_LIFECYCLE_EVENT_TYPES, 5)).thenReturn(1L);

        SimpleMeterRegistry disabledRegistry = new SimpleMeterRegistry();
        new OutboxMetricsService(disabledRegistry, outboxEventRepository, disabledProps);
        assertThat(disabledRegistry.get(OutboxMetricsService.METRIC_PENDING_GAUGE).gauge().value()).isEqualTo(2.0);
        assertThat(disabledRegistry.get(OutboxMetricsService.METRIC_EXHAUSTED_GAUGE).gauge().value()).isEqualTo(1.0);

        OutboxHealthIndicator healthIndicator = new OutboxHealthIndicator(outboxEventRepository, disabledProps);
        var health = healthIndicator.health();
        assertThat(health.getStatus().getCode()).isEqualTo("UP");
        assertThat(health.getDetails())
                .containsEntry("publisherEnabled", false)
                .containsEntry("dlqEnabled", false)
                .containsEntry("pendingExternalEvents", 2L)
                .containsEntry("exhaustedExternalEvents", 1L);
    }

    @Test
    void leavesDlqDisabledByDefaultValidatesDlqConfigAndMapsDlqEnvelopeSafely() throws Exception {
        // Default DLQ disabled -> no-op
        assertThat(new OutboxPublisherProperties().isDlqEnabled()).isFalse();
        assertThat(publisher.forwardExhaustedToDlqBatch()).isZero();

        // dlq-enabled=true without dlq-topic or matching primary topic fails startup
        new ApplicationContextRunner()
                .withUserConfiguration(OutboxPublisherConfig.class)
                .withPropertyValues(
                        "media.outbox.publisher.enabled=true",
                        "spring.kafka.bootstrap-servers=broker:9092",
                        "media.outbox.publisher.topic=circleup.media.lifecycle.test",
                        "media.outbox.publisher.dlq-enabled=true"
                )
                .run(ctx -> assertThat(ctx).hasFailed());

        new ApplicationContextRunner()
                .withUserConfiguration(OutboxPublisherConfig.class)
                .withPropertyValues(
                        "media.outbox.publisher.enabled=true",
                        "spring.kafka.bootstrap-servers=broker:9092",
                        "media.outbox.publisher.topic=circleup.media.lifecycle.test",
                        "media.outbox.publisher.dlq-enabled=true",
                        "media.outbox.publisher.dlq-topic=circleup.media.lifecycle.test"
                )
                .run(ctx -> assertThat(ctx).hasFailed());

        // DLQ serialization handles malformed payload safely and preserves eventId + correlationId
        UUID eventId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        OutboxKafkaMessageMapper.OutboxKafkaMessage dlqMsg = messageMapper.toDlqMessage(
                new ClaimedOutboxEvent(
                        eventId, UUID.randomUUID(), "MEDIA_REJECTED", "MEDIA_ASSET", mediaId, 1,
                        "{corrupt", "corr-dlq-77", NOW),
                4,
                "Malformed JSON payload",
                NOW
        );
        JsonNode dlqJson = objectMapper.readTree(dlqMsg.valueJson());
        assertThat(dlqMsg.messageKey()).isEqualTo(mediaId.toString());
        assertThat(dlqJson.get("eventId").asString()).isEqualTo(eventId.toString());
        assertThat(dlqJson.get("correlationId").asString()).isEqualTo("corr-dlq-77");
        assertThat(dlqJson.get("retryCount").asInt()).isEqualTo(4);
        assertThat(dlqJson.get("failureReason").asString()).isEqualTo("Malformed JSON payload");
        assertThat(dlqJson.get("payloadValid").asBoolean()).isFalse();
    }

    private OutboxEvent buildEvent(UUID id, String eventType, UUID aggregateId, String payload) {
        OutboxEvent event = new OutboxEvent();
        ReflectionTestUtils.setField(event, "id", id);
        event.setEventType(eventType);
        event.setAggregateType("MEDIA_ASSET");
        event.setAggregateId(aggregateId);
        event.setSchemaVersion(1);
        event.setPayload(payload);
        event.setRetryCount(0);
        event.setCreatedAt(NOW);
        event.setNextAttemptAt(NOW);
        return event;
    }
}
