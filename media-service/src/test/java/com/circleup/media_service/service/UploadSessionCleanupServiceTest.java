package com.circleup.media_service.service;

import com.circleup.media_service.config.UploadProperties;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.UploadSession;
import com.circleup.media_service.entity.UploadSessionStatus;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.service.UploadSessionCleanupService.CleanupBatchSummary;
import com.circleup.media_service.service.UploadSessionCleanupStateService.CleanupOutcome;
import com.circleup.media_service.service.UploadSessionCleanupStateService.FailureOutcome;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UploadSessionCleanupServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-24T13:30:00Z");

    @Mock
    private MediaAssetRepository mediaAssetRepository;

    @Mock
    private UploadSessionRepository uploadSessionRepository;

    @Mock
    private StorageQuotaService storageQuotaService;

    @Mock
    private MediaAuditLogRepository mediaAuditLogRepository;

    private UploadProperties uploadProperties;
    private UploadSessionCleanupStateService stateService;
    private UploadSessionCleanupService cleanupService;

    @BeforeEach
    void setUp() {
        uploadProperties = new UploadProperties();
        uploadProperties.setCleanupBatchSize(2);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

        stateService = new UploadSessionCleanupStateService(
                mediaAssetRepository,
                uploadSessionRepository,
                storageQuotaService,
                mediaAuditLogRepository,
                clock
        );
        cleanupService = new UploadSessionCleanupService(
                uploadSessionRepository,
                stateService,
                uploadProperties,
                clock
        );
    }

    @Test
    void processesBoundedBatchAndReleasesExpiredReservationsOnce() {
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();

        MediaAsset asset1 = buildAsset(a1, "group-1", MediaStatus.PENDING_UPLOAD);
        UploadSession session1 = buildSession(s1, asset1, "group-1", UploadSessionStatus.INITIATED, 2048L, NOW.minusSeconds(10));

        MediaAsset asset2 = buildAsset(a2, "group-1", MediaStatus.PENDING_UPLOAD);
        UploadSession session2 = buildSession(s2, asset2, "group-1", UploadSessionStatus.UPLOADING, 1024L, NOW.minusSeconds(5));

        when(uploadSessionRepository.findCleanupCandidateIds(any(), any(), eq(NOW), eq(PageRequest.of(0, 2))))
                .thenReturn(List.of(s1, s2));
        when(uploadSessionRepository.findById(s1)).thenReturn(Optional.of(session1));
        when(uploadSessionRepository.findById(s2)).thenReturn(Optional.of(session2));
        when(mediaAssetRepository.findByIdForUpdate(a1)).thenReturn(Optional.of(asset1));
        when(mediaAssetRepository.findByIdForUpdate(a2)).thenReturn(Optional.of(asset2));
        when(uploadSessionRepository.findByIdForUpdate(s1)).thenReturn(Optional.of(session1));
        when(uploadSessionRepository.findByIdForUpdate(s2)).thenReturn(Optional.of(session2));

        CleanupBatchSummary summary = cleanupService.cleanupStaleReservations();

        assertThat(summary.scannedCount()).isEqualTo(2);
        assertThat(summary.releasedCount()).isEqualTo(2);
        assertThat(summary.releasedBytes()).isEqualTo(3072L);
        assertThat(session1.getStatus()).isEqualTo(UploadSessionStatus.EXPIRED);
        assertThat(session1.getReservedBytes()).isZero();
        assertThat(asset1.getStatus()).isEqualTo(MediaStatus.EXPIRED);
        assertThat(session2.getStatus()).isEqualTo(UploadSessionStatus.EXPIRED);
        assertThat(session2.getReservedBytes()).isZero();
        verify(storageQuotaService).releaseReservation("group-1", 2048L, NOW);
        verify(storageQuotaService).releaseReservation("group-1", 1024L, NOW);

        // Duplicate cleanup execution on already expired session is a safe no-op.
        CleanupOutcome duplicateOutcome = stateService.releaseIfEligible(s1, NOW);
        assertThat(duplicateOutcome.released()).isFalse();
        assertThat(duplicateOutcome.releasedBytes()).isZero();
    }

    @Test
    void retainsReservationForRetryableFailureAndReleasesOnPermanentFailure() {
        UUID s1 = UUID.randomUUID();
        UUID a1 = UUID.randomUUID();
        MediaAsset asset = buildAsset(a1, "group-1", MediaStatus.PENDING_UPLOAD);
        UploadSession session = buildSession(s1, asset, "group-1", UploadSessionStatus.INITIATED, 4096L, NOW.plusSeconds(120));

        when(uploadSessionRepository.findById(s1)).thenReturn(Optional.of(session));
        when(mediaAssetRepository.findByIdForUpdate(a1)).thenReturn(Optional.of(asset));
        when(uploadSessionRepository.findByIdForUpdate(s1)).thenReturn(Optional.of(session));

        // Retryable failure increments attempt count, keeps UPLOADING, and retains reservedBytes.
        FailureOutcome retryable = stateService.recordSessionFailure(s1, false, "Transient upload error");
        assertThat(retryable.released()).isFalse();
        assertThat(retryable.bytes()).isEqualTo(4096L);
        assertThat(session.getAttemptCount()).isEqualTo(1);
        assertThat(session.getStatus()).isEqualTo(UploadSessionStatus.UPLOADING);
        assertThat(session.getReservedBytes()).isEqualTo(4096L);
        verify(storageQuotaService, never()).releaseReservation(any(), any(Long.class), any());

        // Even if asset is marked FAILED_RETRYABLE, cleanup must retain its reservation.
        asset.setStatus(MediaStatus.FAILED_RETRYABLE);
        session.setExpiresAt(NOW.minusSeconds(1));
        assertThat(stateService.releaseIfEligible(s1, NOW).released()).isFalse();
        assertThat(session.getReservedBytes()).isEqualTo(4096L);

        // Permanent failure transitions session -> FAILED, asset -> REJECTED, and releases reservation once.
        FailureOutcome permanent = stateService.recordSessionFailure(s1, true, "Checksum corrupt");
        assertThat(permanent.released()).isTrue();
        assertThat(permanent.bytes()).isEqualTo(4096L);
        assertThat(session.getStatus()).isEqualTo(UploadSessionStatus.FAILED);
        assertThat(session.getReservedBytes()).isZero();
        assertThat(asset.getStatus()).isEqualTo(MediaStatus.REJECTED);
        verify(storageQuotaService).releaseReservation("group-1", 4096L, NOW);
        verify(mediaAuditLogRepository, org.mockito.Mockito.times(2)).save(any(MediaAuditLog.class));
    }

    private MediaAsset buildAsset(UUID id, String groupId, MediaStatus status) {
        MediaAsset asset = new MediaAsset();
        ReflectionTestUtils.setField(asset, "id", id);
        asset.setGroupId(groupId);
        asset.setUploadedBy("actor-1");
        asset.setObjectKey("groups/" + groupId + "/originals/" + id);
        asset.setBucketName("circleup-media");
        asset.setOriginalFilename("photo.png");
        asset.setContentType("image/png");
        asset.setSizeBytes(4096L);
        asset.setStatus(status);
        return asset;
    }

    private UploadSession buildSession(
            UUID id,
            MediaAsset asset,
            String groupId,
            UploadSessionStatus status,
            long reservedBytes,
            Instant expiresAt
    ) {
        UploadSession session = new UploadSession();
        ReflectionTestUtils.setField(session, "id", id);
        session.setMediaAsset(asset);
        session.setGroupId(groupId);
        session.setUserId("actor-1");
        session.setObjectKey(asset.getObjectKey());
        session.setExpectedContentType("image/png");
        session.setExpectedSizeBytes(reservedBytes);
        session.setReservedBytes(reservedBytes);
        session.setStatus(status);
        session.setExpiresAt(expiresAt);
        return session;
    }
}
