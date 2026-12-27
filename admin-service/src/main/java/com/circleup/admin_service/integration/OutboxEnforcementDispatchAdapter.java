package com.circleup.admin_service.integration;

import com.circleup.admin_service.config.AdminOutboxPublisherProperties;
import com.circleup.admin_service.config.CorrelationIdSupport;
import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.OutboxEvent;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import com.circleup.admin_service.repository.OutboxEventRepository;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import com.circleup.admin_service.grpc.AdminGrpcClientProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

/**
 * Durable transactional outbox adapter for approved moderation enforcement decisions.
 * Persists {@code ADMIN_ENFORCEMENT_REQUESTED} inside the caller's database transaction for
 * approved {@code MEDIA} reports with {@code CONTENT_REMOVAL_REQUESTED}.
 */
@Component
@ConditionalOnProperty(
        name = "circleup.outbox.enforcement.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class OutboxEnforcementDispatchAdapter implements EnforcementDispatchPort {

    public static final String EVENT_ADMIN_ENFORCEMENT_REQUESTED = "ADMIN_ENFORCEMENT_REQUESTED";
    public static final String AGGREGATE_TYPE_REPORT = "REPORT";

    private static final Logger log = LoggerFactory.getLogger(OutboxEnforcementDispatchAdapter.class);

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final AdminOutboxPublisherProperties publisherProperties;
    private final boolean grpcEnforcementEnabled;

    public OutboxEnforcementDispatchAdapter(
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper,
            AdminOutboxPublisherProperties publisherProperties
    ) {
        this(outboxEventRepository, objectMapper, publisherProperties, false);
    }

    @Autowired
    public OutboxEnforcementDispatchAdapter(
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper,
            AdminOutboxPublisherProperties publisherProperties,
            AdminGrpcClientProperties grpcClientProperties
    ) {
        this(
                outboxEventRepository,
                objectMapper,
                publisherProperties,
                grpcClientProperties != null && grpcClientProperties.isEnabled()
        );
    }

    private OutboxEnforcementDispatchAdapter(
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper,
            AdminOutboxPublisherProperties publisherProperties,
            boolean grpcEnforcementEnabled
    ) {
        this.outboxEventRepository = Objects.requireNonNull(
                outboxEventRepository, "outboxEventRepository must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.publisherProperties = Objects.requireNonNull(
                publisherProperties, "publisherProperties must not be null");
        this.grpcEnforcementEnabled = grpcEnforcementEnabled;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordPendingEnforcement(EnforcementDispatchCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("EnforcementDispatchCommand must not be null");
        }
        if (grpcEnforcementEnabled) {
            // Synchronous gRPC mode owns enforcement execution; do not emit duplicate Kafka takedown commands.
            return;
        }
        if (command.reportStatus() != ReportStatus.APPROVED
                || command.targetType() != TargetType.MEDIA
                || command.instruction() != EnforcementInstruction.CONTENT_REMOVAL_REQUESTED) {
            return;
        }
        if (command.reportId() == null || command.moderationActionId() == null) {
            throw new IllegalArgumentException("reportId and moderationActionId must not be null");
        }
        if (!StringUtils.hasText(command.targetId())) {
            throw new IllegalArgumentException("targetId must not be blank for MEDIA enforcement");
        }
        if (!StringUtils.hasText(command.actorId()) || !StringUtils.hasText(command.reason())) {
            throw new IllegalArgumentException("actorId and reason must not be blank for enforcement");
        }

        if (outboxEventRepository.existsByAggregateTypeAndAggregateIdAndEventType(
                AGGREGATE_TYPE_REPORT, command.reportId(), EVENT_ADMIN_ENFORCEMENT_REQUESTED)) {
            return;
        }

        Instant occurredAt = command.occurredAt() != null ? command.occurredAt() : Instant.now();
        String correlationId = resolveCorrelationId();
        String normalizedTargetMediaId = command.targetId().trim();
        String normalizedActorId = command.actorId().trim();
        String normalizedReason = command.reason().trim();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", EVENT_ADMIN_ENFORCEMENT_REQUESTED);
        payload.put("reportId", command.reportId().toString());
        payload.put("moderationActionId", command.moderationActionId().toString());
        payload.put("targetType", command.targetType().name());
        payload.put("targetMediaId", normalizedTargetMediaId);
        payload.put("enforcementInstruction", command.instruction().name());
        payload.put("actorId", normalizedActorId);
        payload.put("reason", normalizedReason);
        payload.put("occurredAt", occurredAt.toString());
        payload.put("correlationId", correlationId);

        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setEventType(EVENT_ADMIN_ENFORCEMENT_REQUESTED);
        outboxEvent.setSchemaVersion(1);
        outboxEvent.setAggregateType(AGGREGATE_TYPE_REPORT);
        outboxEvent.setAggregateId(command.reportId());
        outboxEvent.setPayload(objectMapper.writeValueAsString(payload));
        outboxEvent.setCorrelationId(correlationId);
        outboxEvent.setRetryCount(0);
        outboxEvent.setNextAttemptAt(occurredAt);
        outboxEvent.setCreatedAt(occurredAt);
        OutboxEvent saved = outboxEventRepository.save(outboxEvent);

        if (!publisherProperties.isEnabled()) {
            log.warn(
                    "Persisted pending {} outbox event {} for reportId={} targetMediaId={} (Kafka publishing is disabled; delivery remains pending)",
                    EVENT_ADMIN_ENFORCEMENT_REQUESTED,
                    saved.getId(),
                    command.reportId(),
                    normalizedTargetMediaId
            );
        } else {
            log.info(
                    "Queued {} outbox event {} for reportId={} targetMediaId={}",
                    EVENT_ADMIN_ENFORCEMENT_REQUESTED,
                    saved.getId(),
                    command.reportId(),
                    normalizedTargetMediaId
            );
        }
    }

    private String resolveCorrelationId() {
        String existing = CorrelationIdSupport.currentCorrelationId(null);
        if (StringUtils.hasText(existing)) {
            return CorrelationIdSupport.resolveOrGenerate(existing);
        }
        return UUID.randomUUID().toString();
    }
}
