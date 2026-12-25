package com.circleup.expense_service.service;

import com.circleup.expense_service.repository.IdempotencyRecordRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class IdempotencyCleanupServiceTest {

    @Mock
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Test
    void shouldSkipScheduledCleanupWhenDisabled() {
        IdempotencyCleanupService service =
                new IdempotencyCleanupService(idempotencyRecordRepository, false, 168L);

        service.runScheduledCleanup();

        verify(idempotencyRecordRepository, never()).deleteExpiredRecords(any());
    }

    @Test
    void shouldDeleteExpiredRecordsUsingConfiguredRetentionWhenEnabled() {
        when(idempotencyRecordRepository.deleteExpiredRecords(any())).thenReturn(3);
        IdempotencyCleanupService service =
                new IdempotencyCleanupService(idempotencyRecordRepository, true, 48L);

        Instant beforeCall = Instant.now().minus(48L, ChronoUnit.HOURS).minusSeconds(2);
        service.runScheduledCleanup();
        Instant afterCall = Instant.now().minus(48L, ChronoUnit.HOURS).plusSeconds(2);

        ArgumentCaptor<Instant> cutoffCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(idempotencyRecordRepository).deleteExpiredRecords(cutoffCaptor.capture());
        Instant captured = cutoffCaptor.getValue();
        assertFalse(captured.isBefore(beforeCall));
        assertFalse(captured.isAfter(afterCall));
    }

    @Test
    void shouldRejectUnsafeRetentionPeriodUnderOneHour() {
        IdempotencyCleanupService service =
                new IdempotencyCleanupService(idempotencyRecordRepository, true, 0L);

        assertThrows(IllegalArgumentException.class, service::purgeExpiredRecords);
        verify(idempotencyRecordRepository, never()).deleteExpiredRecords(any());
    }
}
