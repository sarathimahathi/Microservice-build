package com.circleup.expense_service.service;

import com.circleup.expense_service.entity.OutboxEvent;
import com.circleup.expense_service.filter.CorrelationIdFilter;
import com.circleup.expense_service.repository.OutboxEventRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxServiceTest {

    @Mock
    private OutboxEventRepository outboxEventRepository;

    private OutboxService outboxService;

    @BeforeEach
    void setUp() {
        outboxService = new OutboxService(outboxEventRepository, new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void shouldSaveUnpublishedOutboxEventWithFallbackCorrelationIdWhenMdcIsEmpty() {
        UUID aggregateId = UUID.randomUUID();
        when(outboxEventRepository.save(any(OutboxEvent.class))).thenAnswer(inv -> inv.getArgument(0));

        OutboxEvent saved = outboxService.recordEvent(
                "SETTLEMENT_RECORDED",
                aggregateId,
                Map.of("settlementId", aggregateId.toString(), "amountMinor", 2500L)
        );

        verify(outboxEventRepository).save(saved);
        assertEquals("SETTLEMENT_RECORDED", saved.getEventType());
        assertEquals(aggregateId, saved.getAggregateId());
        assertEquals(1, saved.getSchemaVersion());
        assertEquals(0, saved.getRetryCount());
        assertNull(saved.getPublishedAt());
        assertNotNull(saved.getCorrelationId());
        assertDoesNotThrow(() -> UUID.fromString(saved.getCorrelationId()));
        assertTrue(saved.getPayload().contains("\"amountMinor\":2500"));
    }

    @Test
    void shouldCaptureCorrelationIdFromMdcWhenAvailable() {
        UUID aggregateId = UUID.randomUUID();
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-from-request-42");
        when(outboxEventRepository.save(any(OutboxEvent.class))).thenAnswer(inv -> inv.getArgument(0));

        OutboxEvent saved = outboxService.recordEvent(
                "EXPENSE_CREATED",
                aggregateId,
                Map.of("expenseId", aggregateId.toString())
        );

        assertEquals("corr-from-request-42", saved.getCorrelationId());
    }
}
