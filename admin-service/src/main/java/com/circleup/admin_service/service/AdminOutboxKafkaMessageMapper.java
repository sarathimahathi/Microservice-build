package com.circleup.admin_service.service;

import com.circleup.admin_service.service.AdminOutboxPublishStateService.ClaimedOutboxEvent;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Maps claimed {@code outbox_events} rows into a versioned JSON Kafka message envelope.
 */
@Component
public class AdminOutboxKafkaMessageMapper {

    private final ObjectMapper objectMapper;

    public AdminOutboxKafkaMessageMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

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

            String messageKey = payloadNode.hasNonNull("targetMediaId")
                    && !payloadNode.get("targetMediaId").asString().isBlank()
                    ? payloadNode.get("targetMediaId").asString()
                    : event.aggregateId().toString();

            Map<String, Object> envelope = new LinkedHashMap<>();
            envelope.put("eventId", event.eventId().toString());
            envelope.put("eventType", event.eventType());
            envelope.put("schemaVersion", event.schemaVersion());
            envelope.put("occurredAt", occurredAt);
            envelope.put("aggregateType", event.aggregateType());
            envelope.put("aggregateId", event.aggregateId().toString());
            if (event.correlationId() != null && !event.correlationId().isBlank()) {
                envelope.put("correlationId", event.correlationId());
            }
            envelope.put("payload", payloadNode);

            String valueJson = objectMapper.writeValueAsString(envelope);
            return new OutboxKafkaMessage(messageKey, valueJson);
        } catch (JacksonException ex) {
            throw new OutboxSerializationException("Failed to serialize outbox event envelope", ex);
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
