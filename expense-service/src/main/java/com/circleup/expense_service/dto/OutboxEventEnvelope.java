package com.circleup.expense_service.dto;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record OutboxEventEnvelope(
        UUID eventId,
        String eventType,
        int schemaVersion,
        Instant occurredAt,
        String producer,
        UUID aggregateId,
        String correlationId,
        JsonNode payload
) {
}
