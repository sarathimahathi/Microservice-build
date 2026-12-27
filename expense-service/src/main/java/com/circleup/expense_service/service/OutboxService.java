package com.circleup.expense_service.service;

import com.circleup.expense_service.entity.OutboxEvent;
import com.circleup.expense_service.filter.CorrelationIdFilter;
import com.circleup.expense_service.repository.OutboxEventRepository;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.UUID;

@Service
public class OutboxService {

    private static final int DEFAULT_SCHEMA_VERSION = 1;

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public OutboxService(
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper) {

        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * Stores an unpublished domain event in the outbox table inside the active transaction.
     */
    public OutboxEvent recordEvent(
            String eventType,
            UUID aggregateId,
            Map<String, Object> payload) {

        OutboxEvent event = new OutboxEvent();
        event.setEventType(eventType);
        event.setAggregateId(aggregateId);
        event.setSchemaVersion(DEFAULT_SCHEMA_VERSION);
        event.setPayload(objectMapper.writeValueAsString(payload));
        event.setCorrelationId(resolveCorrelationIdFromContext());
        event.setRetryCount(0);
        event.setPublishedAt(null);

        return outboxEventRepository.save(event);
    }

    private String resolveCorrelationIdFromContext() {
        String mdcValue = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (CorrelationIdFilter.isValid(mdcValue)) {
            return mdcValue.trim();
        }
        return UUID.randomUUID().toString();
    }
}
