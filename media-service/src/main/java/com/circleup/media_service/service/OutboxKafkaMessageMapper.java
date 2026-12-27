package com.circleup.media_service.service;

import com.circleup.media_service.service.OutboxPublishStateService.ClaimedOutboxEvent;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Maps stored {@code outbox_events} rows into a versioned JSON Kafka message envelope without
 * modifying persisted PostgreSQL payloads.
 *
 * <p>Pending external contract decisions remain cleanly isolated here:
 * {@code producer} name, {@code correlationId} propagation, final nested {@code payload} schema,
 * and Kafka partition key ({@code mediaAssetId} vs {@code groupId}).
 */
@Component
public class OutboxKafkaMessageMapper {

    private final ObjectMapper objectMapper;

    public OutboxKafkaMessageMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Wraps the claimed outbox record into a versioned JSON envelope keyed by {@code aggregateId}.
     */
    public OutboxKafkaMessage toKafkaMessage(ClaimedOutboxEvent event) {
        if (event == null) {
            throw new IllegalArgumentException("Claimed outbox event must not be null");
        }
        if (event.payloadJson() == null || event.payloadJson().isBlank()) {
            throw new OutboxSerializationException("Outbox event payload JSON is empty");
        }

        try {
            JsonNode payloadNode = objectMapper.readTree(event.payloadJson());
            if (payloadNode == null || !payloadNode.isObject()) {
                throw new OutboxSerializationException("Outbox event payload must be a JSON object");
            }

            String occurredAt = payloadNode.hasNonNull("occurredAt")
                    ? payloadNode.get("occurredAt").asString()
                    : event.createdAt().toString();

            Map<String, Object> envelope = new LinkedHashMap<>();
            envelope.put("eventId", event.eventId().toString());
            envelope.put("eventType", event.eventType());
            envelope.put("schemaVersion", event.schemaVersion());
            envelope.put("occurredAt", occurredAt);
            envelope.put("aggregateType", event.aggregateType());
            envelope.put("aggregateId", event.aggregateId().toString());
            if (event.correlationId() != null) {
                envelope.put("correlationId", event.correlationId());
            }
            envelope.put("payload", payloadNode);

            String valueJson = objectMapper.writeValueAsString(envelope);
            return new OutboxKafkaMessage(event.aggregateId().toString(), valueJson);
        } catch (JacksonException ex) {
            throw new OutboxSerializationException("Failed to serialize outbox event envelope", ex);
        }
    }

    /**
     * Wraps an exhausted outbox event for optional DLQ forwarding while preserving the original
     * {@code eventId}, {@code correlationId}, and safe failure diagnostics. Handles unparseable
     * original payloads safely so serialization-poisoned exhausted events can still reach the DLQ.
     */
    public OutboxKafkaMessage toDlqMessage(
            ClaimedOutboxEvent event,
            int retryCount,
            String failureReason,
            Instant failedAt
    ) {
        if (event == null) {
            throw new IllegalArgumentException("Claimed outbox event must not be null");
        }
        try {
            Map<String, Object> dlqEnvelope = new LinkedHashMap<>();
            dlqEnvelope.put("eventId", event.eventId().toString());
            dlqEnvelope.put("eventType", event.eventType());
            dlqEnvelope.put("schemaVersion", event.schemaVersion());
            dlqEnvelope.put("aggregateType", event.aggregateType());
            dlqEnvelope.put("aggregateId", event.aggregateId().toString());
            if (event.correlationId() != null) {
                dlqEnvelope.put("correlationId", event.correlationId());
            }
            dlqEnvelope.put("originalCreatedAt", event.createdAt() != null ? event.createdAt().toString() : null);
            dlqEnvelope.put("failedAt", failedAt != null ? failedAt.toString() : Instant.now().toString());
            dlqEnvelope.put("retryCount", retryCount);
            dlqEnvelope.put("failureReason",
                    (failureReason != null && !failureReason.isBlank()) ? failureReason : "Retries exhausted");

            JsonNode parsedPayload = null;
            if (event.payloadJson() != null && !event.payloadJson().isBlank()) {
                try {
                    parsedPayload = objectMapper.readTree(event.payloadJson());
                } catch (JacksonException ignored) {
                    parsedPayload = null;
                }
            }
            if (parsedPayload != null && parsedPayload.isObject()) {
                dlqEnvelope.put("payload", parsedPayload);
            } else {
                dlqEnvelope.put("payloadValid", false);
            }

            String valueJson = objectMapper.writeValueAsString(dlqEnvelope);
            return new OutboxKafkaMessage(event.aggregateId().toString(), valueJson);
        } catch (JacksonException ex) {
            throw new OutboxSerializationException("Failed to serialize DLQ outbox message", ex);
        }
    }

    public record OutboxKafkaMessage(String messageKey, String valueJson) {
    }

    public static class OutboxSerializationException extends RuntimeException {
        public OutboxSerializationException(String message) {
            super(message);
        }

        public OutboxSerializationException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
