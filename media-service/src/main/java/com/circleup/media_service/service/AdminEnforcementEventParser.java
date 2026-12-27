package com.circleup.media_service.service;

import com.circleup.media_service.config.CorrelationIdSupport;
import com.circleup.media_service.exception.NonRetryableModerationEventException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Parses and strictly validates Admin Service moderation Kafka envelopes against the confirmed
 * Phase B outbox contract. Authoritative identifiers are read exclusively from the validated JSON
 * payload rather than Kafka message keys.
 */
@Component
public class AdminEnforcementEventParser {

    public static final String EVENT_ADMIN_ENFORCEMENT_REQUESTED = "ADMIN_ENFORCEMENT_REQUESTED";
    public static final int SUPPORTED_SCHEMA_VERSION = 1;
    public static final String SUPPORTED_AGGREGATE_TYPE = "REPORT";
    public static final String SUPPORTED_TARGET_TYPE = "MEDIA";
    public static final String SUPPORTED_INSTRUCTION = "CONTENT_REMOVAL_REQUESTED";
    private static final int MAX_TARGET_MEDIA_ID_LENGTH = 64;

    private final ObjectMapper objectMapper;

    public AdminEnforcementEventParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Parses raw Kafka JSON into either a supported {@link ParseResult.Supported} command or a
     * valid {@link ParseResult.Unsupported} event outside Media takedown scope, throwing
     * {@link NonRetryableModerationEventException} for malformed or invalid contract payloads.
     */
    public ParseResult parse(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            throw new NonRetryableModerationEventException(
                    "EMPTY_EVENT", "Admin enforcement Kafka payload must not be blank");
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(rawJson);
        } catch (JacksonException ex) {
            throw new NonRetryableModerationEventException(
                    "INVALID_JSON", "Failed to parse Admin enforcement event JSON", ex);
        }

        if (root == null || !root.isObject()) {
            throw new NonRetryableModerationEventException(
                    "INVALID_ENVELOPE", "Admin enforcement event root must be a JSON object");
        }

        UUID eventId = requireUuid(root, "eventId", "INVALID_EVENT_ID");
        String eventType = requireNonBlankText(root, "eventType", "MISSING_EVENT_TYPE");
        int schemaVersion = requirePositiveInt(root, "schemaVersion", "INVALID_SCHEMA_VERSION");
        Instant envelopeOccurredAt = requireInstant(root, "occurredAt", "INVALID_OCCURRED_AT");
        String aggregateType = requireNonBlankText(root, "aggregateType", "MISSING_AGGREGATE_TYPE");
        UUID aggregateId = requireUuid(root, "aggregateId", "INVALID_AGGREGATE_ID");
        JsonNode payloadNode = requireObject(root, "payload", "MISSING_PAYLOAD");

        String envelopeCorrelationId = normalizeOptionalCorrelationId(root.get("correlationId"));

        if (!EVENT_ADMIN_ENFORCEMENT_REQUESTED.equals(eventType)) {
            return new ParseResult.Unsupported(
                    UnsupportedReason.UNSUPPORTED_EVENT_TYPE,
                    eventId,
                    eventType,
                    null,
                    null,
                    envelopeCorrelationId,
                    "Unsupported eventType: " + eventType
            );
        }

        if (schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            return new ParseResult.Unsupported(
                    UnsupportedReason.UNSUPPORTED_SCHEMA_VERSION,
                    eventId,
                    eventType,
                    null,
                    null,
                    envelopeCorrelationId,
                    "Unsupported schemaVersion: " + schemaVersion
            );
        }

        if (!SUPPORTED_AGGREGATE_TYPE.equals(aggregateType)) {
            throw new NonRetryableModerationEventException(
                    "UNEXPECTED_AGGREGATE_TYPE",
                    "Expected aggregateType REPORT for ADMIN_ENFORCEMENT_REQUESTED but got " + aggregateType
            );
        }

        if (payloadNode.has("eventType") && !payloadNode.get("eventType").isNull()) {
            String payloadEventType = requireNonBlankText(payloadNode, "eventType", "MISSING_PAYLOAD_EVENT_TYPE");
            if (!EVENT_ADMIN_ENFORCEMENT_REQUESTED.equals(payloadEventType)) {
                throw new NonRetryableModerationEventException(
                        "MISMATCHED_EVENT_TYPE",
                        "Envelope eventType and payload.eventType do not match"
                );
            }
        }

        UUID reportId = requireUuid(payloadNode, "reportId", "INVALID_REPORT_ID");
        if (!aggregateId.equals(reportId)) {
            throw new NonRetryableModerationEventException(
                    "MISMATCHED_REPORT_ID",
                    "Envelope aggregateId does not match payload.reportId"
            );
        }

        UUID moderationActionId = requireUuid(payloadNode, "moderationActionId", "INVALID_MODERATION_ACTION_ID");
        String targetType = requireNonBlankText(payloadNode, "targetType", "MISSING_TARGET_TYPE");
        String rawTargetMediaId = requireNonBlankText(payloadNode, "targetMediaId", "MISSING_TARGET_MEDIA_ID");
        if (rawTargetMediaId.length() > MAX_TARGET_MEDIA_ID_LENGTH) {
            throw new NonRetryableModerationEventException(
                    "INVALID_TARGET_MEDIA_ID",
                    "payload.targetMediaId exceeds maximum length of " + MAX_TARGET_MEDIA_ID_LENGTH
            );
        }
        String enforcementInstruction = requireNonBlankText(
                payloadNode, "enforcementInstruction", "MISSING_ENFORCEMENT_INSTRUCTION");
        String actorId = requireNonBlankText(payloadNode, "actorId", "MISSING_ACTOR_ID");
        String reason = requireNonBlankText(payloadNode, "reason", "MISSING_REASON");
        Instant payloadOccurredAt = requireInstant(payloadNode, "occurredAt", "INVALID_PAYLOAD_OCCURRED_AT");

        String payloadCorrelationId = requireNonBlankText(payloadNode, "correlationId", "MISSING_CORRELATION_ID");
        String resolvedCorrelationId = CorrelationIdSupport.normalizeIfValid(
                envelopeCorrelationId != null ? envelopeCorrelationId : payloadCorrelationId
        );
        if (resolvedCorrelationId == null) {
            resolvedCorrelationId = CorrelationIdSupport.normalizeIfValid(payloadCorrelationId);
        }
        if (resolvedCorrelationId == null) {
            resolvedCorrelationId = UUID.randomUUID().toString();
        }

        if (!SUPPORTED_TARGET_TYPE.equals(targetType)) {
            return new ParseResult.Unsupported(
                    UnsupportedReason.UNSUPPORTED_TARGET_TYPE,
                    eventId,
                    eventType,
                    targetType,
                    enforcementInstruction,
                    resolvedCorrelationId,
                    "Unsupported targetType: " + targetType
            );
        }

        if (!SUPPORTED_INSTRUCTION.equals(enforcementInstruction)) {
            return new ParseResult.Unsupported(
                    UnsupportedReason.UNSUPPORTED_INSTRUCTION,
                    eventId,
                    eventType,
                    targetType,
                    enforcementInstruction,
                    resolvedCorrelationId,
                    "Unsupported enforcementInstruction: " + enforcementInstruction
            );
        }

        UUID targetMediaUuid;
        try {
            targetMediaUuid = UUID.fromString(rawTargetMediaId);
        } catch (IllegalArgumentException ex) {
            throw new NonRetryableModerationEventException(
                    "INVALID_TARGET_MEDIA_ID",
                    "payload.targetMediaId is not a valid UUID for MEDIA target",
                    ex
            );
        }

        Instant effectiveOccurredAt = payloadOccurredAt != null ? payloadOccurredAt : envelopeOccurredAt;
        return new ParseResult.Supported(new AdminEnforcementEvent(
                eventId,
                eventType,
                schemaVersion,
                effectiveOccurredAt,
                aggregateType,
                aggregateId,
                reportId,
                moderationActionId,
                targetType,
                targetMediaUuid,
                rawTargetMediaId,
                enforcementInstruction,
                actorId,
                reason,
                resolvedCorrelationId
        ));
    }

    private UUID requireUuid(JsonNode node, String field, String errorCode) {
        String text = requireNonBlankText(node, field, errorCode);
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException ex) {
            throw new NonRetryableModerationEventException(
                    errorCode, "Field '" + field + "' must be a valid UUID", ex);
        }
    }

    private String requireNonBlankText(JsonNode node, String field, String errorCode) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isString()) {
            throw new NonRetryableModerationEventException(
                    errorCode, "Missing or non-string field '" + field + "'");
        }
        String trimmed = value.asString().trim();
        if (trimmed.isEmpty()) {
            throw new NonRetryableModerationEventException(
                    errorCode, "Field '" + field + "' must not be blank");
        }
        return trimmed;
    }

    private int requirePositiveInt(JsonNode node, String field, String errorCode) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isIntegralNumber()) {
            throw new NonRetryableModerationEventException(
                    errorCode, "Missing or non-integer field '" + field + "'");
        }
        int parsed = value.asInt();
        if (parsed <= 0) {
            throw new NonRetryableModerationEventException(
                    errorCode, "Field '" + field + "' must be positive");
        }
        return parsed;
    }

    private Instant requireInstant(JsonNode node, String field, String errorCode) {
        String text = requireNonBlankText(node, field, errorCode);
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException ex) {
            throw new NonRetryableModerationEventException(
                    errorCode, "Field '" + field + "' must be a valid ISO-8601 Instant", ex);
        }
    }

    private JsonNode requireObject(JsonNode node, String field, String errorCode) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isObject()) {
            throw new NonRetryableModerationEventException(
                    errorCode, "Missing or non-object field '" + field + "'");
        }
        return value;
    }

    private String normalizeOptionalCorrelationId(JsonNode node) {
        if (node == null || node.isNull() || !node.isString()) {
            return null;
        }
        return CorrelationIdSupport.normalizeIfValid(node.asString());
    }

    public sealed interface ParseResult permits ParseResult.Supported, ParseResult.Unsupported {
        record Supported(AdminEnforcementEvent event) implements ParseResult {
        }

        record Unsupported(
                UnsupportedReason reason,
                UUID eventId,
                String eventType,
                String targetType,
                String enforcementInstruction,
                String correlationId,
                String detail
        ) implements ParseResult {
        }
    }

    public enum UnsupportedReason {
        UNSUPPORTED_EVENT_TYPE,
        UNSUPPORTED_SCHEMA_VERSION,
        UNSUPPORTED_TARGET_TYPE,
        UNSUPPORTED_INSTRUCTION
    }
}
