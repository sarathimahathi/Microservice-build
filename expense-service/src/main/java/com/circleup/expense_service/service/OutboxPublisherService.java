package com.circleup.expense_service.service;

import com.circleup.expense_service.dto.OutboxEventEnvelope;
import com.circleup.expense_service.entity.OutboxEvent;
import com.circleup.expense_service.filter.CorrelationIdFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
@ConditionalOnProperty(
        name = "circleup.outbox.publisher.enabled",
        havingValue = "true"
)
public class OutboxPublisherService {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisherService.class);
    private static final long LEASE_BUFFER_SECONDS = 30L;

    private final OutboxBatchService outboxBatchService;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String expenseTopic;
    private final String settlementTopic;
    private final String producerName;
    private final int batchSize;
    private final long ackTimeoutMs;
    private final long effectiveLeaseSeconds;
    private final int maxRetries;
    private final long retryBackoffSeconds;

    public OutboxPublisherService(
            OutboxBatchService outboxBatchService,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            @Value("${circleup.kafka.topics.expense-events:circleup.expense.events.v1}") String expenseTopic,
            @Value("${circleup.kafka.topics.settlement-events:circleup.settlement.events.v1}") String settlementTopic,
            @Value("${circleup.outbox.producer:expense-service}") String producerName,
            @Value("${circleup.outbox.publisher.batch-size:10}") int batchSize,
            @Value("${circleup.outbox.publisher.ack-timeout-ms:5000}") long ackTimeoutMs,
            @Value("${circleup.outbox.publisher.lease-seconds:120}") long configuredLeaseSeconds,
            @Value("${circleup.outbox.publisher.max-retries:5}") int maxRetries,
            @Value("${circleup.outbox.publisher.retry-backoff-seconds:30}") long retryBackoffSeconds) {

        this.outboxBatchService = outboxBatchService;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.expenseTopic = expenseTopic;
        this.settlementTopic = settlementTopic;
        this.producerName = producerName;
        this.batchSize = Math.max(1, batchSize);
        this.ackTimeoutMs = Math.max(1000L, ackTimeoutMs);
        long minSafeLeaseSeconds = ((this.batchSize * this.ackTimeoutMs) + 999L) / 1000L + LEASE_BUFFER_SECONDS;
        this.effectiveLeaseSeconds = Math.max(configuredLeaseSeconds, minSafeLeaseSeconds);
        this.maxRetries = Math.max(1, maxRetries);
        this.retryBackoffSeconds = Math.max(1L, retryBackoffSeconds);
    }

    @Scheduled(fixedDelayString = "${circleup.outbox.publisher.delay-ms:5000}")
    public void publishPendingEvents() {
        List<OutboxEvent> batch = outboxBatchService.claimNextBatch(
                batchSize,
                maxRetries,
                effectiveLeaseSeconds
        );

        for (OutboxEvent event : batch) {
            if (Thread.currentThread().isInterrupted()) {
                log.warn("Outbox publisher thread is interrupted; stopping remaining batch.");
                break;
            }
            if (!publishSingleEvent(event)) {
                break;
            }
        }
    }

    private boolean publishSingleEvent(OutboxEvent event) {
        try {
            String topic = resolveTopic(event.getEventType());
            String messageKey = event.getAggregateId().toString();
            String envelopeJson = buildEnvelopeJson(event);

            kafkaTemplate.send(topic, messageKey, envelopeJson)
                    .get(ackTimeoutMs, TimeUnit.MILLISECONDS);

            outboxBatchService.markPublished(event.getId(), event.getClaimToken());
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while publishing outbox event {}; stopping remaining batch.", event.getId());
            return false;
        } catch (Exception ex) {
            log.warn("Failed to publish outbox event {} (type={}): {}",
                    event.getId(), event.getEventType(), ex.getMessage());
            outboxBatchService.markFailed(
                    event.getId(),
                    event.getClaimToken(),
                    ex.getMessage(),
                    maxRetries,
                    retryBackoffSeconds
            );
            return true;
        }
    }

    String buildEnvelopeJson(OutboxEvent event) {
        JsonNode payloadNode = objectMapper.readTree(event.getPayload());
        int schemaVersion = event.getSchemaVersion() == null ? 1 : event.getSchemaVersion();
        Instant occurredAt = event.getCreatedAt() == null ? Instant.now() : event.getCreatedAt();
        String correlationId = resolveCorrelationId(event);

        OutboxEventEnvelope envelope = new OutboxEventEnvelope(
                event.getId(),
                event.getEventType(),
                schemaVersion,
                occurredAt,
                producerName,
                event.getAggregateId(),
                correlationId,
                payloadNode
        );

        return objectMapper.writeValueAsString(envelope);
    }

    String resolveTopic(String eventType) {
        if (eventType == null) {
            throw new IllegalArgumentException("Outbox eventType is required");
        }
        return switch (eventType) {
            case "EXPENSE_CREATED", "EXPENSE_CANCELLED", "EXPENSE_ADJUSTED" -> expenseTopic;
            case "SETTLEMENT_RECORDED", "SETTLEMENT_CANCELLED" -> settlementTopic;
            default -> throw new IllegalArgumentException("Unsupported outbox eventType: " + eventType);
        };
    }

    private String resolveCorrelationId(OutboxEvent event) {
        if (CorrelationIdFilter.isValid(event.getCorrelationId())) {
            return event.getCorrelationId().trim();
        }
        return event.getId().toString();
    }

    public long getEffectiveLeaseSeconds() {
        return effectiveLeaseSeconds;
    }
}
