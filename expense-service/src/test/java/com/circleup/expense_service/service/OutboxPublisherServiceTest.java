package com.circleup.expense_service.service;

import com.circleup.expense_service.entity.OutboxEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxPublisherServiceTest {

    private static final String EXPENSE_TOPIC = "circleup.expense.events.v1";
    private static final String SETTLEMENT_TOPIC = "circleup.settlement.events.v1";

    @Mock
    private OutboxBatchService outboxBatchService;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private ObjectMapper objectMapper;
    private OutboxPublisherService publisherService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        publisherService = new OutboxPublisherService(
                outboxBatchService,
                kafkaTemplate,
                objectMapper,
                EXPENSE_TOPIC,
                SETTLEMENT_TOPIC,
                "expense-service",
                10,
                5000L,
                120L,
                5,
                30L
        );
    }

    @Test
    void shouldRouteAllFiveEventTypesToAgreedTopics() {
        assertEquals(EXPENSE_TOPIC, publisherService.resolveTopic("EXPENSE_CREATED"));
        assertEquals(EXPENSE_TOPIC, publisherService.resolveTopic("EXPENSE_CANCELLED"));
        assertEquals(EXPENSE_TOPIC, publisherService.resolveTopic("EXPENSE_ADJUSTED"));
        assertEquals(SETTLEMENT_TOPIC, publisherService.resolveTopic("SETTLEMENT_RECORDED"));
        assertEquals(SETTLEMENT_TOPIC, publisherService.resolveTopic("SETTLEMENT_CANCELLED"));
    }

    @Test
    void shouldEnsureLeaseExceedsWorstCaseBatchProcessingTime() {
        OutboxPublisherService shortConfiguredLease = new OutboxPublisherService(
                outboxBatchService,
                kafkaTemplate,
                objectMapper,
                EXPENSE_TOPIC,
                SETTLEMENT_TOPIC,
                "expense-service",
                10,
                5000L,
                30L,
                5,
                30L
        );

        // 10 * 5s = 50s batch processing + 30s safety buffer = 80s minimum
        assertTrue(shortConfiguredLease.getEffectiveLeaseSeconds() >= 80L);
    }

    @Test
    void shouldPublishEightFieldEnvelopeWithNestedPayloadAndMarkPublishedAfterAck() {
        UUID eventId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();
        UUID aggregateId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-12-23T18:00:00Z");

        OutboxEvent event = buildEvent(
                eventId,
                claimToken,
                "EXPENSE_CREATED",
                aggregateId,
                "corr-99",
                "{\"expenseId\":\"" + aggregateId + "\",\"amountMinor\":5000}",
                createdAt
        );

        when(outboxBatchService.claimNextBatch(10, 5, 120L)).thenReturn(List.of(event));
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));

        publisherService.publishPendingEvents();

        ArgumentCaptor<String> topicCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> valueCaptor = ArgumentCaptor.forClass(String.class);

        verify(kafkaTemplate).send(topicCaptor.capture(), keyCaptor.capture(), valueCaptor.capture());
        verify(outboxBatchService).markPublished(eventId, claimToken);
        verify(outboxBatchService, never()).markFailed(any(), any(), any(), anyInt(), anyLong());

        assertEquals(EXPENSE_TOPIC, topicCaptor.getValue());
        assertEquals(aggregateId.toString(), keyCaptor.getValue());

        JsonNode envelope = objectMapper.readTree(valueCaptor.getValue());
        assertEquals(eventId.toString(), envelope.get("eventId").asText());
        assertEquals("EXPENSE_CREATED", envelope.get("eventType").asText());
        assertEquals(1, envelope.get("schemaVersion").asInt());
        assertEquals(createdAt.toString(), envelope.get("occurredAt").asText());
        assertEquals("expense-service", envelope.get("producer").asText());
        assertEquals(aggregateId.toString(), envelope.get("aggregateId").asText());
        assertEquals("corr-99", envelope.get("correlationId").asText());
        assertTrue(envelope.get("payload").isObject());
        assertEquals(5000L, envelope.get("payload").get("amountMinor").asLong());
    }

    @Test
    void shouldUseSafeFallbackCorrelationIdForHistoricalRows() {
        UUID eventId = UUID.randomUUID();
        UUID aggregateId = UUID.randomUUID();
        OutboxEvent legacyEvent = buildEvent(
                eventId,
                UUID.randomUUID(),
                "SETTLEMENT_RECORDED",
                aggregateId,
                null,
                "{\"settlementId\":\"" + aggregateId + "\"}",
                Instant.now()
        );

        String json = publisherService.buildEnvelopeJson(legacyEvent);
        JsonNode envelope = objectMapper.readTree(json);

        assertEquals(eventId.toString(), envelope.get("correlationId").asText());
    }

    @Test
    void shouldIsolateFailureAndContinuePublishingRemainingBatchEvents() {
        UUID failingId = UUID.randomUUID();
        UUID failingToken = UUID.randomUUID();
        UUID healthyId = UUID.randomUUID();
        UUID healthyToken = UUID.randomUUID();
        UUID agg1 = UUID.randomUUID();
        UUID agg2 = UUID.randomUUID();

        OutboxEvent failingEvent = buildEvent(
                failingId, failingToken, "EXPENSE_CREATED", agg1, "corr-1", "{\"amountMinor\":100}", Instant.now());
        OutboxEvent healthyEvent = buildEvent(
                healthyId, healthyToken, "SETTLEMENT_RECORDED", agg2, "corr-2", "{\"amountMinor\":200}", Instant.now());

        when(outboxBatchService.claimNextBatch(10, 5, 120L))
                .thenReturn(List.of(failingEvent, healthyEvent));

        CompletableFuture<SendResult<String, String>> failedFuture = new CompletableFuture<>();
        failedFuture.completeExceptionally(new RuntimeException("Kafka broker unavailable"));

        when(kafkaTemplate.send(EXPENSE_TOPIC, agg1.toString(), publisherService.buildEnvelopeJson(failingEvent)))
                .thenReturn(failedFuture);
        when(kafkaTemplate.send(SETTLEMENT_TOPIC, agg2.toString(), publisherService.buildEnvelopeJson(healthyEvent)))
                .thenReturn(CompletableFuture.completedFuture(null));

        publisherService.publishPendingEvents();

        verify(outboxBatchService, never()).markPublished(eq(failingId), any());
        verify(outboxBatchService).markFailed(
                eq(failingId), eq(failingToken), contains("Kafka broker unavailable"), eq(5), eq(30L));
        verify(outboxBatchService).markPublished(healthyId, healthyToken);
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldStopBatchOnInterruptionWithoutMarkingUnprocessedEventsFailed() throws Exception {
        UUID firstId = UUID.randomUUID();
        UUID firstToken = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();
        UUID secondToken = UUID.randomUUID();
        UUID thirdId = UUID.randomUUID();
        UUID thirdToken = UUID.randomUUID();
        UUID agg1 = UUID.randomUUID();
        UUID agg2 = UUID.randomUUID();
        UUID agg3 = UUID.randomUUID();

        OutboxEvent firstEvent = buildEvent(
                firstId, firstToken, "EXPENSE_CREATED", agg1, "corr-1", "{\"amountMinor\":100}", Instant.now());
        OutboxEvent secondEvent = buildEvent(
                secondId, secondToken, "EXPENSE_ADJUSTED", agg2, "corr-2", "{\"amountMinor\":200}", Instant.now());
        OutboxEvent thirdEvent = buildEvent(
                thirdId, thirdToken, "SETTLEMENT_RECORDED", agg3, "corr-3", "{\"amountMinor\":300}", Instant.now());

        when(outboxBatchService.claimNextBatch(10, 5, 120L))
                .thenReturn(List.of(firstEvent, secondEvent, thirdEvent));

        CompletableFuture<SendResult<String, String>> interruptedFuture = mock(CompletableFuture.class);
        when(interruptedFuture.get(5000L, TimeUnit.MILLISECONDS))
                .thenThrow(new InterruptedException("Thread interrupted"));

        when(kafkaTemplate.send(EXPENSE_TOPIC, agg1.toString(), publisherService.buildEnvelopeJson(firstEvent)))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(kafkaTemplate.send(EXPENSE_TOPIC, agg2.toString(), publisherService.buildEnvelopeJson(secondEvent)))
                .thenReturn(interruptedFuture);

        try {
            publisherService.publishPendingEvents();

            assertTrue(Thread.currentThread().isInterrupted());
            verify(outboxBatchService).markPublished(firstId, firstToken);
            verify(outboxBatchService, never()).markPublished(eq(secondId), any());
            verify(outboxBatchService, never()).markPublished(eq(thirdId), any());
            verify(outboxBatchService, never()).markFailed(any(), any(), any(), anyInt(), anyLong());
            verify(kafkaTemplate, never()).send(
                    eq(SETTLEMENT_TOPIC),
                    eq(agg3.toString()),
                    anyString()
            );
            assertEquals(0, secondEvent.getRetryCount());
            assertEquals(0, thirdEvent.getRetryCount());
        } finally {
            Thread.interrupted();
        }
    }

    private OutboxEvent buildEvent(
            UUID id,
            UUID claimToken,
            String eventType,
            UUID aggregateId,
            String correlationId,
            String payload,
            Instant createdAt) {

        OutboxEvent event = new OutboxEvent();
        ReflectionTestUtils.setField(event, "id", id);
        ReflectionTestUtils.setField(event, "createdAt", createdAt);
        event.setClaimToken(claimToken);
        event.setEventType(eventType);
        event.setAggregateId(aggregateId);
        event.setSchemaVersion(1);
        event.setCorrelationId(correlationId);
        event.setPayload(payload);
        event.setRetryCount(0);
        return event;
    }
}
