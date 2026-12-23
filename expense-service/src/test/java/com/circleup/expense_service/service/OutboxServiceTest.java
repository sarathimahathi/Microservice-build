package com.circleup.expense_service.service;

import com.circleup.expense_service.entity.OutboxEvent;
import com.circleup.expense_service.repository.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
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

    @Test
    void shouldSaveUnpublishedOutboxEventWithSchemaVersionOne() {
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
        assertNull(saved.getPublishedAt());
        assertTrue(saved.getPayload().contains("\"amountMinor\":2500"));
    }
}
