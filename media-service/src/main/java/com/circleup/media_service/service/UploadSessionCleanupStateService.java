package com.circleup.media_service.service;

import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.UploadSession;
import com.circleup.media_service.entity.UploadSessionStatus;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Executes short per-session transactions to expire/release quota reservations and handle
 * retryable versus permanent upload-session failures.
 *
 * <p>All lock acquisitions strictly follow {@code MediaAsset -> UploadSession -> StorageUsage}
 * ordering so concurrent upload completions and cleanup runs never deadlock.
 */
@Service
public class UploadSessionCleanupStateService {

    private final MediaAssetRepository mediaAssetRepository;
    private final UploadSessionRepository uploadSessionRepository;
    private final StorageQuotaService storageQuotaService;
    private final MediaAuditLogRepository mediaAuditLogRepository;
    private final Clock clock;

    public UploadSessionCleanupStateService(
            MediaAssetRepository mediaAssetRepository,
            UploadSessionRepository uploadSessionRepository,
            StorageQuotaService storageQuotaService,
            MediaAuditLogRepository mediaAuditLogRepository,
            Clock clock
    ) {
        this.mediaAssetRepository = mediaAssetRepository;
        this.uploadSessionRepository = uploadSessionRepository;
        this.storageQuotaService = storageQuotaService;
        this.mediaAuditLogRepository = mediaAuditLogRepository;
        this.clock = clock;
    }

    /**
     * Releases reserved quota once for an expired or permanently failed/cancelled upload session,
     * preserving retryable operations and never touching completed uploads.
     */
    @Transactional
    public CleanupOutcome releaseIfEligible(UUID sessionId, Instant now) {
        if (sessionId == null) {
            return CleanupOutcome.skipped();
        }
        Instant effectiveNow = now != null ? now : clock.instant();

        UploadSession initial = uploadSessionRepository.findById(sessionId).orElse(null);
        if (initial == null || initial.getMediaAsset() == null) {
            return CleanupOutcome.skipped();
        }

        MediaAsset asset = mediaAssetRepository.findByIdForUpdate(initial.getMediaAsset().getId()).orElse(null);
        UploadSession session = uploadSessionRepository.findByIdForUpdate(sessionId).orElse(null);
        if (asset == null || session == null) {
            return CleanupOutcome.skipped();
        }

        if (asset.getStatus() == MediaStatus.FAILED_RETRYABLE
                || asset.getStatus() == MediaStatus.UPLOADED
                || asset.getStatus() == MediaStatus.PROCESSING
                || asset.getStatus() == MediaStatus.READY
                || asset.getStatus() == MediaStatus.MODERATED_REMOVED
                || session.getStatus() == UploadSessionStatus.COMPLETED) {
            return CleanupOutcome.skipped();
        }

        boolean expiredActive = (session.getStatus() == UploadSessionStatus.INITIATED
                || session.getStatus() == UploadSessionStatus.UPLOADING)
                && !session.getExpiresAt().isAfter(effectiveNow);
        boolean terminalWithReservation = (session.getStatus() == UploadSessionStatus.FAILED
                || session.getStatus() == UploadSessionStatus.CANCELLED
                || session.getStatus() == UploadSessionStatus.EXPIRED)
                && session.getReservedBytes() != null
                && session.getReservedBytes() > 0L;

        if (!expiredActive && !terminalWithReservation) {
            return CleanupOutcome.skipped();
        }

        long bytesToRelease = session.getReservedBytes() != null ? session.getReservedBytes() : 0L;
        if (bytesToRelease < 0L) {
            throw new IllegalStateException("Negative reservedBytes detected on upload session " + session.getId());
        }
        if (bytesToRelease > 0L) {
            storageQuotaService.releaseReservation(session.getGroupId(), bytesToRelease, effectiveNow);
        }

        if (session.getStatus() == UploadSessionStatus.INITIATED
                || session.getStatus() == UploadSessionStatus.UPLOADING) {
            session.setStatus(UploadSessionStatus.EXPIRED);
        }
        session.setReservedBytes(0L);
        session.setUpdatedAt(effectiveNow);
        uploadSessionRepository.save(session);

        if (asset.getStatus() == MediaStatus.PENDING_UPLOAD) {
            asset.setStatus(MediaStatus.EXPIRED);
            asset.setUpdatedAt(effectiveNow);
            mediaAssetRepository.save(asset);
        }

        recordAuditLog(
                session.getGroupId(),
                session.getUserId(),
                expiredActive ? "UPLOAD_SESSION_EXPIRED" : "UPLOAD_RESERVATION_RELEASED",
                session.getId(),
                "Released " + bytesToRelease + " reserved bytes",
                effectiveNow
        );

        return CleanupOutcome.released(bytesToRelease);
    }

    /**
     * Records either a retryable upload attempt failure (retaining reserved quota) or a
     * permanent failure (transitioning to {@code FAILED}/{@code REJECTED} and releasing quota once).
     */
    @Transactional
    public FailureOutcome recordSessionFailure(UUID sessionId, boolean permanent, String reason) {
        if (sessionId == null) {
            throw new IllegalArgumentException("sessionId must not be null");
        }

        UploadSession initial = uploadSessionRepository.findById(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("Upload session was not found"));
        MediaAsset asset = mediaAssetRepository.findByIdForUpdate(initial.getMediaAsset().getId())
                .orElseThrow(() -> new ResourceNotFoundException("Media asset was not found"));
        UploadSession session = uploadSessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("Upload session was not found"));

        if ((session.getStatus() != UploadSessionStatus.INITIATED
                && session.getStatus() != UploadSessionStatus.UPLOADING)
                || asset.getStatus() == MediaStatus.MODERATED_REMOVED) {
            long existingReserved = session.getReservedBytes() != null ? session.getReservedBytes() : 0L;
            return FailureOutcome.ignored(existingReserved);
        }

        Instant now = clock.instant();
        String safeReason = sanitizeReason(reason);
        session.setAttemptCount(session.getAttemptCount() + 1);
        session.setLastError(safeReason);
        session.setUpdatedAt(now);

        long currentReserved = session.getReservedBytes() != null ? session.getReservedBytes() : 0L;
        if (currentReserved < 0L) {
            throw new IllegalStateException("Negative reservedBytes detected on upload session " + session.getId());
        }

        if (!permanent) {
            session.setStatus(UploadSessionStatus.UPLOADING);
            uploadSessionRepository.save(session);
            recordAuditLog(
                    session.getGroupId(),
                    session.getUserId(),
                    "UPLOAD_ATTEMPT_FAILED_RETRYABLE",
                    session.getId(),
                    safeReason,
                    now
            );
            return FailureOutcome.retained(currentReserved);
        }

        if (currentReserved > 0L) {
            storageQuotaService.releaseReservation(session.getGroupId(), currentReserved, now);
        }
        session.setStatus(UploadSessionStatus.FAILED);
        session.setReservedBytes(0L);
        uploadSessionRepository.save(session);

        if (asset.getStatus() == MediaStatus.PENDING_UPLOAD || asset.getStatus() == MediaStatus.FAILED_RETRYABLE) {
            asset.setStatus(MediaStatus.REJECTED);
            asset.setProcessingError(safeReason);
            asset.setUpdatedAt(now);
            mediaAssetRepository.save(asset);
        }

        recordAuditLog(
                session.getGroupId(),
                session.getUserId(),
                "UPLOAD_SESSION_FAILED_PERMANENT",
                session.getId(),
                safeReason,
                now
        );
        return FailureOutcome.released(currentReserved);
    }

    private void recordAuditLog(
            String groupId,
            String actorUserId,
            String action,
            UUID sessionId,
            String reason,
            Instant createdAt
    ) {
        MediaAuditLog auditLog = new MediaAuditLog();
        auditLog.setGroupId(groupId);
        auditLog.setActorUserId(actorUserId);
        auditLog.setAction(action);
        auditLog.setTargetType("UPLOAD_SESSION");
        auditLog.setTargetId(sessionId);
        auditLog.setReason(reason);
        auditLog.setCreatedAt(createdAt);
        mediaAuditLogRepository.save(auditLog);
    }

    private String sanitizeReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return "Upload failed";
        }
        String trimmed = reason.trim();
        return trimmed.length() > 500 ? trimmed.substring(0, 500) : trimmed;
    }

    public record CleanupOutcome(boolean released, long releasedBytes) {
        public static CleanupOutcome skipped() {
            return new CleanupOutcome(false, 0L);
        }

        public static CleanupOutcome released(long bytes) {
            return new CleanupOutcome(true, bytes);
        }
    }

    public record FailureOutcome(boolean released, boolean ignored, long bytes) {
        public static FailureOutcome retained(long bytes) {
            return new FailureOutcome(false, false, bytes);
        }

        public static FailureOutcome released(long bytes) {
            return new FailureOutcome(true, false, bytes);
        }

        public static FailureOutcome ignored(long bytes) {
            return new FailureOutcome(false, true, bytes);
        }
    }
}
