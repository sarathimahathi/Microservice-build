package com.circleup.expense_service.integration;

import com.circleup.expense_service.entity.OutboxEvent;
import com.circleup.expense_service.repository.OutboxEventRepository;
import com.circleup.expense_service.service.OutboxBatchService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class OutboxClaimingIntegrationTest {

    @Autowired
    private OutboxBatchService outboxBatchService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Test
    void shouldClaimBoundedBatchLockRowsAndRetainExhaustedEvents() {
        List<UUID> createdIds = new ArrayList<>();
        try {
            OutboxEvent e1 = saveEvent("EXPENSE_CREATED", 0, null);
            OutboxEvent e2 = saveEvent("EXPENSE_ADJUSTED", 0, null);
            OutboxEvent e3 = saveEvent("SETTLEMENT_RECORDED", 0, null);
            OutboxEvent futureRetry = saveEvent("EXPENSE_CANCELLED", 1, Instant.now().plusSeconds(300));
            OutboxEvent exhausted = saveEvent("SETTLEMENT_CANCELLED", 5, null);

            createdIds.addAll(List.of(
                    e1.getId(), e2.getId(), e3.getId(), futureRetry.getId(), exhausted.getId()));

            // Claim batch size 2: should claim 2 eligible rows and set lockedUntil + claimToken.
            List<OutboxEvent> firstBatch = outboxBatchService.claimNextBatch(2, 5, 120);
            assertEquals(2, firstBatch.size());
            assertTrue(firstBatch.stream().allMatch(e -> e.getLockedUntil() != null));
            assertTrue(firstBatch.stream().allMatch(e -> e.getClaimToken() != null));

            // Next claim should skip the 2 locked rows, futureRetry, and exhausted; claims remaining 1 row.
            List<OutboxEvent> secondBatch = outboxBatchService.claimNextBatch(2, 5, 120);
            assertEquals(1, secondBatch.size());
            assertTrue(firstBatch.stream().noneMatch(e -> e.getId().equals(secondBatch.get(0).getId())));

            // Exhausted event must still be retained in outbox_events (never deleted).
            assertTrue(outboxEventRepository.findById(exhausted.getId()).isPresent());

            // Stale claim token cannot mark an event failed or published.
            OutboxEvent claimedEvent = secondBatch.get(0);
            UUID failedId = claimedEvent.getId();
            UUID currentToken = claimedEvent.getClaimToken();
            UUID staleToken = UUID.randomUUID();

            assertFalse(outboxBatchService.markFailed(failedId, staleToken, "Stale error", 5, 30));
            assertFalse(outboxBatchService.markPublished(failedId, staleToken));

            OutboxEvent unchangedAfterStale = outboxEventRepository.findById(failedId).orElseThrow();
            assertEquals(0, unchangedAfterStale.getRetryCount());
            assertNull(unchangedAfterStale.getLastError());
            assertNull(unchangedAfterStale.getPublishedAt());
            assertEquals(currentToken, unchangedAfterStale.getClaimToken());

            // Current claim token can mark an event failed: stable eventId retained, retryCount incremented, backoff set.
            assertTrue(outboxBatchService.markFailed(failedId, currentToken, "Broker timeout", 5, 30));

            OutboxEvent reloaded = outboxEventRepository.findById(failedId).orElseThrow();
            assertEquals(failedId, reloaded.getId());
            assertEquals(1, reloaded.getRetryCount());
            assertEquals("Broker timeout", reloaded.getLastError());
            assertNotNull(reloaded.getNextAttemptAt());
            assertNull(reloaded.getLockedUntil());
            assertNull(reloaded.getClaimToken());
            assertNull(reloaded.getPublishedAt());

            // Current claim token can mark an event published; stale token afterward is rejected.
            OutboxEvent eventToPublish = firstBatch.get(0);
            UUID publishToken = eventToPublish.getClaimToken();
            assertTrue(outboxBatchService.markPublished(eventToPublish.getId(), publishToken));

            OutboxEvent publishedEvent = outboxEventRepository.findById(eventToPublish.getId()).orElseThrow();
            assertNotNull(publishedEvent.getPublishedAt());
            assertNull(publishedEvent.getLockedUntil());
            assertNull(publishedEvent.getClaimToken());
            assertFalse(outboxBatchService.markPublished(eventToPublish.getId(), publishToken));
        } finally {
            outboxEventRepository.deleteAllById(createdIds);
        }
    }

    @Test
    void shouldRejectStalePublisherAfterLeaseExpiryAndReclaim() {
        List<UUID> createdIds = new ArrayList<>();
        try {
            OutboxEvent event = saveEvent("EXPENSE_CREATED", 0, null);
            createdIds.add(event.getId());

            List<OutboxEvent> firstClaim = outboxBatchService.claimNextBatch(10, 5, 120);
            assertEquals(1, firstClaim.size());
            UUID staleToken = firstClaim.get(0).getClaimToken();

            // Simulate lease expiry in DB so another publisher reclaims the event.
            OutboxEvent expiredRow = outboxEventRepository.findById(event.getId()).orElseThrow();
            expiredRow.setLockedUntil(Instant.now().minusSeconds(10));
            outboxEventRepository.saveAndFlush(expiredRow);

            List<OutboxEvent> secondClaim = outboxBatchService.claimNextBatch(10, 5, 120);
            assertEquals(1, secondClaim.size());
            UUID newToken = secondClaim.get(0).getClaimToken();
            assertNotEquals(staleToken, newToken);

            // Stale publisher cannot mark published or failed after reclaim.
            assertFalse(outboxBatchService.markPublished(event.getId(), staleToken));
            assertFalse(outboxBatchService.markFailed(event.getId(), staleToken, "Late timeout", 5, 30));

            OutboxEvent stillOwnedBySecondPublisher = outboxEventRepository.findById(event.getId()).orElseThrow();
            assertNull(stillOwnedBySecondPublisher.getPublishedAt());
            assertEquals(0, stillOwnedBySecondPublisher.getRetryCount());
            assertEquals(newToken, stillOwnedBySecondPublisher.getClaimToken());

            // Current owner succeeds.
            assertTrue(outboxBatchService.markPublished(event.getId(), newToken));
            OutboxEvent finalState = outboxEventRepository.findById(event.getId()).orElseThrow();
            assertNotNull(finalState.getPublishedAt());
            assertNull(finalState.getClaimToken());
        } finally {
            outboxEventRepository.deleteAllById(createdIds);
        }
    }

    @Test
    void shouldObserveAndSafelyRequeueExhaustedEventsWithoutDeleting() {
        List<UUID> createdIds = new ArrayList<>();
        try {
            OutboxEvent exhausted = saveEvent("EXPENSE_CREATED", 5, null);
            exhausted.setLastError("Broker timeout after max retries");
            outboxEventRepository.saveAndFlush(exhausted);
            createdIds.add(exhausted.getId());

            assertEquals(1L, outboxBatchService.countExhaustedEvents(5));
            List<OutboxEvent> exhaustedEvents = outboxBatchService.findExhaustedEvents(5);
            assertTrue(exhaustedEvents.stream().anyMatch(e -> e.getId().equals(exhausted.getId())));

            // Cannot be claimed until explicitly requeued.
            assertTrue(outboxBatchService.claimNextBatch(10, 5, 120).isEmpty());

            // Safe requeue resets retryCount and makes it claimable again while preserving row & ID.
            assertTrue(outboxBatchService.requeueExhaustedEvent(exhausted.getId()));
            assertEquals(0L, outboxBatchService.countExhaustedEvents(5));

            List<OutboxEvent> reclaimed = outboxBatchService.claimNextBatch(10, 5, 120);
            assertEquals(1, reclaimed.size());
            assertEquals(exhausted.getId(), reclaimed.get(0).getId());
            assertEquals(0, reclaimed.get(0).getRetryCount());
        } finally {
            outboxEventRepository.deleteAllById(createdIds);
        }
    }

    private OutboxEvent saveEvent(String eventType, int retryCount, Instant nextAttemptAt) {
        OutboxEvent event = new OutboxEvent();
        event.setEventType(eventType);
        event.setAggregateId(UUID.randomUUID());
        event.setSchemaVersion(1);
        event.setCorrelationId("corr-claim-test");
        event.setPayload("{\"test\":true}");
        event.setRetryCount(retryCount);
        event.setNextAttemptAt(nextAttemptAt);
        return outboxEventRepository.save(event);
    }
}
