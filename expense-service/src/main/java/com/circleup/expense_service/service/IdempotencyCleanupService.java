package com.circleup.expense_service.service;

import com.circleup.expense_service.repository.IdempotencyRecordRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Service
public class IdempotencyCleanupService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyCleanupService.class);
    private static final long MIN_RETENTION_HOURS = 1L;

    private final IdempotencyRecordRepository idempotencyRecordRepository;
    private final boolean enabled;
    private final long retentionHours;

    public IdempotencyCleanupService(
            IdempotencyRecordRepository idempotencyRecordRepository,
            @Value("${circleup.idempotency.cleanup.enabled:false}") boolean enabled,
            @Value("${circleup.idempotency.cleanup.retention-hours:168}") long retentionHours) {
        this.idempotencyRecordRepository = idempotencyRecordRepository;
        this.enabled = enabled;
        this.retentionHours = retentionHours;
    }

    @Scheduled(fixedDelayString = "${circleup.idempotency.cleanup.delay-ms:3600000}")
    @Transactional
    public void runScheduledCleanup() {
        if (!enabled) {
            return;
        }
        int deleted = purgeExpiredRecords();
        if (deleted > 0) {
            log.info("Purged {} expired idempotency record(s) older than {} hour(s).",
                    deleted, retentionHours);
        }
    }

    @Transactional
    public int purgeExpiredRecords() {
        if (retentionHours < MIN_RETENTION_HOURS) {
            throw new IllegalArgumentException(
                    "Idempotency retention period must be at least 1 hour");
        }
        Instant cutoff = Instant.now().minus(retentionHours, ChronoUnit.HOURS);
        return purgeExpiredBefore(cutoff);
    }

    @Transactional
    public int purgeExpiredBefore(Instant cutoff) {
        if (cutoff == null) {
            throw new IllegalArgumentException("Cleanup cutoff timestamp is required");
        }
        return idempotencyRecordRepository.deleteExpiredRecords(cutoff);
    }
}
