package com.circleup.media_service.service;

import com.circleup.media_service.exception.NonRetryableModerationEventException;
import com.circleup.media_service.service.AdminEnforcementEventParser.ParseResult;
import com.circleup.media_service.service.AdminEnforcementEventParser.UnsupportedReason;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdminEnforcementEventParserTest {

    private AdminEnforcementEventParser parser;

    @BeforeEach
    void setUp() {
        parser = new AdminEnforcementEventParser(new ObjectMapper());
    }

    @Test
    void parsesValidAdminEnforcementRequestedEventUsingPayloadTargetMediaId() {
        UUID eventId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();

        String json = validEnvelopeJson(
                eventId.toString(),
                "ADMIN_ENFORCEMENT_REQUESTED",
                1,
                reportId.toString(),
                actionId.toString(),
                "MEDIA",
                mediaId.toString(),
                "CONTENT_REMOVAL_REQUESTED"
        );

        ParseResult result = parser.parse(json);

        assertThat(result).isInstanceOf(ParseResult.Supported.class);
        AdminEnforcementEvent event = ((ParseResult.Supported) result).event();
        assertThat(event.eventId()).isEqualTo(eventId);
        assertThat(event.eventType()).isEqualTo("ADMIN_ENFORCEMENT_REQUESTED");
        assertThat(event.schemaVersion()).isEqualTo(1);
        assertThat(event.occurredAt()).isEqualTo(Instant.parse("2026-12-25T08:00:00Z"));
        assertThat(event.aggregateType()).isEqualTo("REPORT");
        assertThat(event.aggregateId()).isEqualTo(reportId);
        assertThat(event.reportId()).isEqualTo(reportId);
        assertThat(event.moderationActionId()).isEqualTo(actionId);
        assertThat(event.targetType()).isEqualTo("MEDIA");
        assertThat(event.targetMediaId()).isEqualTo(mediaId);
        assertThat(event.enforcementInstruction()).isEqualTo("CONTENT_REMOVAL_REQUESTED");
        assertThat(event.actorId()).isEqualTo("mod-user-1");
        assertThat(event.reason()).isEqualTo("Confirmed policy violation");
        assertThat(event.correlationId()).isEqualTo("corr-admin-123");
    }

    @Test
    void rejectsInvalidJsonAndBlankPayloadsAsNonRetryable() {
        assertThatThrownBy(() -> parser.parse("{not-valid-json"))
                .isInstanceOf(NonRetryableModerationEventException.class)
                .hasFieldOrPropertyWithValue("errorCode", "INVALID_JSON");

        assertThatThrownBy(() -> parser.parse("   "))
                .isInstanceOf(NonRetryableModerationEventException.class)
                .hasFieldOrPropertyWithValue("errorCode", "EMPTY_EVENT");
    }

    @Test
    void rejectsMissingRequiredFieldsAsNonRetryable() {
        String missingReason = """
                {
                  "eventId": "%s",
                  "eventType": "ADMIN_ENFORCEMENT_REQUESTED",
                  "schemaVersion": 1,
                  "occurredAt": "2026-12-25T08:00:00Z",
                  "aggregateType": "REPORT",
                  "aggregateId": "%s",
                  "payload": {
                    "eventType": "ADMIN_ENFORCEMENT_REQUESTED",
                    "reportId": "%s",
                    "moderationActionId": "%s",
                    "targetType": "MEDIA",
                    "targetMediaId": "%s",
                    "enforcementInstruction": "CONTENT_REMOVAL_REQUESTED",
                    "actorId": "mod-user-1",
                    "occurredAt": "2026-12-25T08:00:00Z",
                    "correlationId": "corr-1"
                  }
                }
                """;
        UUID reportId = UUID.randomUUID();
        String json = missingReason.formatted(
                UUID.randomUUID(), reportId, reportId, UUID.randomUUID(), UUID.randomUUID());

        assertThatThrownBy(() -> parser.parse(json))
                .isInstanceOf(NonRetryableModerationEventException.class)
                .hasFieldOrPropertyWithValue("errorCode", "MISSING_REASON");
    }

    @Test
    void returnsUnsupportedForOtherValidEventTypeTargetTypeAndInstruction() {
        UUID reportId = UUID.randomUUID();

        ParseResult otherEventType = parser.parse(validEnvelopeJson(
                UUID.randomUUID().toString(),
                "ADMIN_AUDIT_EXPORTED",
                1,
                reportId.toString(),
                UUID.randomUUID().toString(),
                "MEDIA",
                UUID.randomUUID().toString(),
                "CONTENT_REMOVAL_REQUESTED"
        ));
        assertThat(otherEventType).isInstanceOf(ParseResult.Unsupported.class);
        assertThat(((ParseResult.Unsupported) otherEventType).reason())
                .isEqualTo(UnsupportedReason.UNSUPPORTED_EVENT_TYPE);

        ParseResult otherTargetType = parser.parse(validEnvelopeJson(
                UUID.randomUUID().toString(),
                "ADMIN_ENFORCEMENT_REQUESTED",
                1,
                reportId.toString(),
                UUID.randomUUID().toString(),
                "GROUP",
                "grp-42",
                "CONTENT_REMOVAL_REQUESTED"
        ));
        assertThat(otherTargetType).isInstanceOf(ParseResult.Unsupported.class);
        assertThat(((ParseResult.Unsupported) otherTargetType).reason())
                .isEqualTo(UnsupportedReason.UNSUPPORTED_TARGET_TYPE);

        ParseResult otherInstruction = parser.parse(validEnvelopeJson(
                UUID.randomUUID().toString(),
                "ADMIN_ENFORCEMENT_REQUESTED",
                1,
                reportId.toString(),
                UUID.randomUUID().toString(),
                "MEDIA",
                UUID.randomUUID().toString(),
                "USER_WARNED"
        ));
        assertThat(otherInstruction).isInstanceOf(ParseResult.Unsupported.class);
        assertThat(((ParseResult.Unsupported) otherInstruction).reason())
                .isEqualTo(UnsupportedReason.UNSUPPORTED_INSTRUCTION);
    }

    @Test
    void rejectsInvalidUuidIdentifiersAsNonRetryable() {
        UUID reportId = UUID.randomUUID();

        assertThatThrownBy(() -> parser.parse(validEnvelopeJson(
                "not-a-uuid",
                "ADMIN_ENFORCEMENT_REQUESTED",
                1,
                reportId.toString(),
                UUID.randomUUID().toString(),
                "MEDIA",
                UUID.randomUUID().toString(),
                "CONTENT_REMOVAL_REQUESTED"
        )))
                .isInstanceOf(NonRetryableModerationEventException.class)
                .hasFieldOrPropertyWithValue("errorCode", "INVALID_EVENT_ID");

        assertThatThrownBy(() -> parser.parse(validEnvelopeJson(
                UUID.randomUUID().toString(),
                "ADMIN_ENFORCEMENT_REQUESTED",
                1,
                reportId.toString(),
                "bad-action-id",
                "MEDIA",
                UUID.randomUUID().toString(),
                "CONTENT_REMOVAL_REQUESTED"
        )))
                .isInstanceOf(NonRetryableModerationEventException.class)
                .hasFieldOrPropertyWithValue("errorCode", "INVALID_MODERATION_ACTION_ID");

        assertThatThrownBy(() -> parser.parse(validEnvelopeJson(
                UUID.randomUUID().toString(),
                "ADMIN_ENFORCEMENT_REQUESTED",
                1,
                reportId.toString(),
                UUID.randomUUID().toString(),
                "MEDIA",
                "not-a-media-uuid",
                "CONTENT_REMOVAL_REQUESTED"
        )))
                .isInstanceOf(NonRetryableModerationEventException.class)
                .hasFieldOrPropertyWithValue("errorCode", "INVALID_TARGET_MEDIA_ID");
    }

    @Test
    void acceptsOptionalEnvelopeCorrelationIdOmissionNanosecondInstantsAndRejectsSchemaOrReportMismatch()
            throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        UUID eventId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        Instant preciseInstant = Instant.parse("2026-12-25T09:05:12.123456789Z");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "ADMIN_ENFORCEMENT_REQUESTED");
        payload.put("reportId", reportId.toString());
        payload.put("moderationActionId", actionId.toString());
        payload.put("targetType", "MEDIA");
        payload.put("targetMediaId", mediaId.toString());
        payload.put("enforcementInstruction", "CONTENT_REMOVAL_REQUESTED");
        payload.put("actorId", "admin-contract-1");
        payload.put("reason", "Contract envelope edge check");
        payload.put("occurredAt", preciseInstant.toString());
        payload.put("correlationId", "corr-payload-only");

        Map<String, Object> envelopeWithoutOuterCorr = new LinkedHashMap<>();
        envelopeWithoutOuterCorr.put("eventId", eventId.toString());
        envelopeWithoutOuterCorr.put("eventType", "ADMIN_ENFORCEMENT_REQUESTED");
        envelopeWithoutOuterCorr.put("schemaVersion", 1);
        envelopeWithoutOuterCorr.put("occurredAt", preciseInstant.toString());
        envelopeWithoutOuterCorr.put("aggregateType", "REPORT");
        envelopeWithoutOuterCorr.put("aggregateId", reportId.toString());
        envelopeWithoutOuterCorr.put("payload", payload);

        ParseResult withoutOuterCorrResult = parser.parse(mapper.writeValueAsString(envelopeWithoutOuterCorr));
        assertThat(withoutOuterCorrResult).isInstanceOf(ParseResult.Supported.class);
        AdminEnforcementEvent parsed = ((ParseResult.Supported) withoutOuterCorrResult).event();
        assertThat(parsed.correlationId()).isEqualTo("corr-payload-only");
        assertThat(parsed.occurredAt()).isEqualTo(preciseInstant);
        assertThat(parsed.targetMediaId()).isEqualTo(mediaId);

        // schemaVersion = 2 -> Unsupported
        Map<String, Object> v2Envelope = new LinkedHashMap<>(envelopeWithoutOuterCorr);
        v2Envelope.put("schemaVersion", 2);
        ParseResult v2Result = parser.parse(mapper.writeValueAsString(v2Envelope));
        assertThat(v2Result).isInstanceOf(ParseResult.Unsupported.class);
        assertThat(((ParseResult.Unsupported) v2Result).reason())
                .isEqualTo(UnsupportedReason.UNSUPPORTED_SCHEMA_VERSION);

        // Mismatched aggregateId vs payload.reportId -> non-retryable contract violation
        Map<String, Object> mismatchedReportEnvelope = new LinkedHashMap<>(envelopeWithoutOuterCorr);
        mismatchedReportEnvelope.put("aggregateId", UUID.randomUUID().toString());
        assertThatThrownBy(() -> parser.parse(mapper.writeValueAsString(mismatchedReportEnvelope)))
                .isInstanceOf(NonRetryableModerationEventException.class)
                .hasFieldOrPropertyWithValue("errorCode", "MISMATCHED_REPORT_ID");
    }

    private String validEnvelopeJson(
            String eventId,
            String eventType,
            int schemaVersion,
            String reportId,
            String moderationActionId,
            String targetType,
            String targetMediaId,
            String instruction
    ) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "%s",
                  "schemaVersion": %d,
                  "occurredAt": "2026-12-25T08:00:00Z",
                  "aggregateType": "REPORT",
                  "aggregateId": "%s",
                  "correlationId": "corr-admin-123",
                  "payload": {
                    "eventType": "%s",
                    "reportId": "%s",
                    "moderationActionId": "%s",
                    "targetType": "%s",
                    "targetMediaId": "%s",
                    "enforcementInstruction": "%s",
                    "actorId": "mod-user-1",
                    "reason": "Confirmed policy violation",
                    "occurredAt": "2026-12-25T08:00:00Z",
                    "correlationId": "corr-admin-123"
                  }
                }
                """.formatted(
                eventId,
                eventType,
                schemaVersion,
                reportId,
                eventType,
                reportId,
                moderationActionId,
                targetType,
                targetMediaId,
                instruction
        );
    }
}
