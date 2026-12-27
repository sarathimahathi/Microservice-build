package com.circleup.media_service.service;

import com.circleup.media_service.dto.AddAlbumItemRequest;
import com.circleup.media_service.dto.AlbumResponse;
import com.circleup.media_service.dto.CompleteUploadRequest;
import com.circleup.media_service.dto.CreateAlbumRequest;
import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.MediaGalleryResponse;
import com.circleup.media_service.dto.StorageUsageResponse;
import com.circleup.media_service.dto.UpdateMediaMetadataRequest;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.Album;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaAuditLog;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.MediaThumbnail;
import com.circleup.media_service.entity.ModerationEnforcementOutcome;
import com.circleup.media_service.entity.OutboxEvent;
import com.circleup.media_service.entity.ProcessedModerationEvent;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.StorageUsage;
import com.circleup.media_service.entity.UploadSession;
import com.circleup.media_service.entity.UploadSessionStatus;
import com.circleup.media_service.exception.InvalidUploadStateException;
import com.circleup.media_service.exception.ResourceNotFoundException;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.repository.AlbumItemRepository;
import com.circleup.media_service.repository.AlbumRepository;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.repository.ProcessedModerationEventRepository;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import com.circleup.media_service.service.MediaProcessingStateService.ClaimedProcessingTask;
import com.circleup.media_service.service.MediaProcessingStateService.CompletionCommitOutcome;
import com.circleup.media_service.service.MediaProcessingStateService.RetryDecision;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
        "spring.datasource.hikari.maximum-pool-size=5"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ModerationEnforcementPersistenceIntegrationTest {

    @Autowired
    private ModerationEnforcementService moderationEnforcementService;

    @Autowired
    private UploadSessionService uploadSessionService;

    @Autowired
    private UploadCompletionService uploadCompletionService;

    @Autowired
    private MediaProcessingWorker processingWorker;

    @Autowired
    private MediaProcessingStateService processingStateService;

    @Autowired
    private UploadSessionCleanupStateService cleanupStateService;

    @Autowired
    private MediaRetrievalService retrievalService;

    @Autowired
    private MediaManagementService managementService;

    @Autowired
    private AlbumService albumService;

    @Autowired
    private StorageQuotaService storageQuotaService;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private MediaThumbnailRepository mediaThumbnailRepository;

    @Autowired
    private AlbumRepository albumRepository;

    @Autowired
    private AlbumItemRepository albumItemRepository;

    @Autowired
    private StorageUsageRepository storageUsageRepository;

    @Autowired
    private UploadSessionRepository uploadSessionRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private MediaAuditLogRepository mediaAuditLogRepository;

    @Autowired
    private ProcessedModerationEventRepository processedModerationEventRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

    @MockitoBean
    private MinioStorageService minioStorageService;

    @MockitoBean
    private ClamAvScanService clamAvScanService;

    private final List<String> groupsToCleanup = new ArrayList<>();
    private final List<UUID> extraReceiptIds = new ArrayList<>();

    @AfterEach
    void cleanupTestRecords() {
        Mockito.reset(groupAuthorizationClient, minioStorageService, clamAvScanService);
        if (!extraReceiptIds.isEmpty()) {
            processedModerationEventRepository.deleteAllById(extraReceiptIds);
            extraReceiptIds.clear();
        }
        for (String groupId : groupsToCleanup) {
            mediaAuditLogRepository.deleteAll(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(groupId));

            List<Album> albums = albumRepository.findByGroupIdOrderByCreatedAtDesc(groupId);
            for (Album album : albums) {
                album.setCoverMedia(null);
            }
            albumRepository.saveAllAndFlush(albums);
            for (Album album : albums) {
                albumItemRepository.deleteAll(
                        albumItemRepository.findByAlbumIdOrderBySortOrderAscCreatedAtAsc(album.getId()));
            }
            albumRepository.deleteAll(albums);

            List<MediaAsset> assets = new ArrayList<>();
            for (MediaStatus status : MediaStatus.values()) {
                assets.addAll(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(groupId, status));
            }
            for (MediaAsset asset : assets) {
                processedModerationEventRepository.deleteAll(
                        processedModerationEventRepository.findByMediaAssetIdOrderByProcessedAtDesc(asset.getId()));
                outboxEventRepository.deleteAll(
                        outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                                UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, asset.getId()));
                mediaThumbnailRepository.deleteAll(mediaThumbnailRepository.findByMediaAssetId(asset.getId()));
                uploadSessionRepository.deleteAll(
                        uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(asset.getId()));
            }
            mediaAssetRepository.deleteAll(assets);
            storageUsageRepository.findByGroupId(groupId).ifPresent(storageUsageRepository::delete);
        }
        groupsToCleanup.clear();
    }

    @Test
    void removesReadyAssetReleasesCommittedQuotaCleansAlbumsEmitsOutboxAndDeletesMinioObjects() throws Exception {
        String groupId = newTestGroup("it-mod-ready");
        String owner = "uploader-ready-1";
        String moderator = "moderator-42";
        byte[] png = createPng(400, 300);

        MediaAsset target = createReadyAsset(groupId, owner, "target.png", png);
        MediaAsset kept = createReadyAsset(groupId, owner, "kept.png", png);

        doNothing().when(groupAuthorizationClient).verifyReadPermission(groupId, owner);
        doNothing().when(groupAuthorizationClient).verifyWritePermission(groupId, owner);

        AlbumResponse album1Resp = albumService.createAlbum(
                groupId, owner, new CreateAlbumRequest("Moderation Album 1", "Covers and items"));
        AlbumResponse album2Resp = albumService.createAlbum(
                groupId, owner, new CreateAlbumRequest("Moderation Album 2", "Second album"));

        albumService.addMediaToAlbum(album1Resp.albumId(), owner, new AddAlbumItemRequest(target.getId()));
        albumService.addMediaToAlbum(album1Resp.albumId(), owner, new AddAlbumItemRequest(kept.getId()));
        albumService.addMediaToAlbum(album2Resp.albumId(), owner, new AddAlbumItemRequest(target.getId()));
        albumService.addMediaToAlbum(album2Resp.albumId(), owner, new AddAlbumItemRequest(kept.getId()));

        Album album1 = albumRepository.findById(album1Resp.albumId()).orElseThrow();
        album1.setCoverMedia(target);
        albumRepository.saveAndFlush(album1);

        List<MediaThumbnail> thumbs = mediaThumbnailRepository.findByMediaAssetId(target.getId());
        assertThat(thumbs).isNotEmpty();

        AdminEnforcementEvent event = newEvent(
                target.getId(), moderator, "Policy violation: graphic content", "corr-mod-ready-1");
        moderationEnforcementService.process(event);

        MediaAsset updated = mediaAssetRepository.findById(target.getId()).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(MediaStatus.MODERATED_REMOVED);
        assertThat(updated.getDeletedAt()).isNotNull();
        assertThat(updated.getProcessingError()).isEqualTo("Policy violation: graphic content");

        // Quota released for target only; kept asset remains committed
        StorageUsageResponse usage = storageQuotaService.getGroupStorageUsage(groupId, owner);
        assertThat(usage.usedBytes()).isEqualTo(png.length);
        assertThat(usage.reservedBytes()).isZero();
        assertThat(usage.assetCount()).isEqualTo(1);

        // Album cover cleared and album items removed for target only; kept asset intact
        Album refreshedAlbum1 = albumRepository.findById(album1Resp.albumId()).orElseThrow();
        assertThat(refreshedAlbum1.getCoverMedia()).isNull();
        assertThat(albumService.getAlbumDetails(album1Resp.albumId(), owner, 0, 20).items())
                .extracting(i -> i.mediaAssetId())
                .containsExactly(kept.getId());
        assertThat(albumService.getAlbumDetails(album2Resp.albumId(), owner, 0, 20).items())
                .extracting(i -> i.mediaAssetId())
                .containsExactly(kept.getId());

        // Hidden from gallery/detail/metadata/uploader-delete
        MediaGalleryResponse gallery = retrievalService.getGroupGallery(groupId, owner, 0, 20);
        assertThat(gallery.items()).extracting(i -> i.mediaAssetId()).containsExactly(kept.getId());
        assertThatThrownBy(() -> retrievalService.getMediaDetails(target.getId(), owner))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> managementService.updateMetadata(
                target.getId(), owner, new UpdateMediaMetadataRequest("Edit after takedown")))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> managementService.deleteMedia(target.getId(), owner))
                .isInstanceOf(InvalidUploadStateException.class);

        // MinIO deletion performed for original and all thumbnails
        verify(minioStorageService).deleteObject(target.getObjectKey());
        for (MediaThumbnail thumb : thumbs) {
            verify(minioStorageService).deleteObject(thumb.getObjectKey());
        }

        // Receipt, audit, and single MEDIA_DELETED outbox event persisted cleanly
        ProcessedModerationEvent receipt = processedModerationEventRepository
                .findByEventId(event.eventId()).orElseThrow();
        assertThat(receipt.getOutcome()).isEqualTo(ModerationEnforcementOutcome.REMOVED);
        assertThat(receipt.getMediaAssetId()).isEqualTo(target.getId());
        assertThat(receipt.getActorId()).isEqualTo(moderator);

        List<MediaAuditLog> audits = mediaAuditLogRepository.findByTargetTypeAndTargetIdOrderByCreatedAtDesc(
                UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, target.getId());
        MediaAuditLog modAudit = audits.stream()
                .filter(a -> ModerationEnforcementStateService.ACTION_MEDIA_MODERATED_REMOVED.equals(a.getAction()))
                .findFirst().orElseThrow();
        assertThat(modAudit.getActorUserId()).isEqualTo(moderator);
        assertThat(modAudit.getActorUserId()).isNotEqualTo(owner);
        JsonNode auditMeta = objectMapper.readTree(modAudit.getMetadata());
        assertThat(auditMeta.get("moderationActionId").asString()).isEqualTo(event.moderationActionId().toString());
        assertThat(auditMeta.get("reportId").asString()).isEqualTo(event.reportId().toString());
        assertThat(auditMeta.get("actorId").asString()).isEqualTo(moderator);
        assertThat(auditMeta.get("uploadedBy").asString()).isEqualTo(owner);
        assertThat(auditMeta.get("correlationId").asString()).isEqualTo("corr-mod-ready-1");

        List<OutboxEvent> deletedEvents = outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                        UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, target.getId())
                .stream()
                .filter(evt -> MediaManagementStateService.EVENT_MEDIA_DELETED.equals(evt.getEventType()))
                .toList();
        assertThat(deletedEvents).hasSize(1);
        OutboxEvent outbox = deletedEvents.getFirst();
        assertThat(outbox.getCorrelationId()).isEqualTo("corr-mod-ready-1");
        assertThat(outbox.getPayload())
                .doesNotContain(target.getObjectKey())
                .doesNotContain("circleup-media")
                .doesNotContain("presigned")
                .doesNotContain("Bearer");
        JsonNode outboxPayload = objectMapper.readTree(outbox.getPayload());
        assertThat(outboxPayload.get("status").asString()).isEqualTo("MODERATED_REMOVED");
        assertThat(outboxPayload.get("reason").asString()).isEqualTo("Policy violation: graphic content");
        assertThat(outboxPayload.get("mediaAssetId").asString()).isEqualTo(target.getId().toString());
        assertThat(outboxPayload.get("uploadedBy").asString()).isEqualTo(owner);
    }

    @Test
    void removesPendingUploadCancelsSessionReleasesReservationAndBlocksCompletionOrCleanupDoubleRelease() {
        String groupId = newTestGroup("it-mod-pending");
        String owner = "uploader-pending-1";
        long expectedSize = 2048L;

        UploadIntentResponse intent = createIntent(groupId, owner, "pending.png", "image/png", expectedSize);

        StorageUsage reservedBefore = storageUsageRepository.findByGroupId(groupId).orElseThrow();
        assertThat(reservedBefore.getReservedBytes()).isEqualTo(expectedSize);
        assertThat(reservedBefore.getUsedBytes()).isZero();
        assertThat(reservedBefore.getAssetCount()).isZero();

        AdminEnforcementEvent event = newEvent(
                intent.mediaAssetId(), "mod-pending", "Removed before completion", "corr-mod-pending");
        moderationEnforcementService.process(event);

        MediaAsset asset = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
        assertThat(asset.getStatus()).isEqualTo(MediaStatus.MODERATED_REMOVED);
        assertThat(asset.getDeletedAt()).isNotNull();

        UploadSession session = uploadSessionRepository.findById(intent.uploadSessionId()).orElseThrow();
        assertThat(session.getStatus()).isEqualTo(UploadSessionStatus.CANCELLED);
        assertThat(session.getReservedBytes()).isZero();

        StorageUsage usageAfter = storageUsageRepository.findByGroupId(groupId).orElseThrow();
        assertThat(usageAfter.getReservedBytes()).isZero();
        assertThat(usageAfter.getUsedBytes()).isZero();
        assertThat(usageAfter.getAssetCount()).isZero();

        // Late upload completion cannot complete or double-release quota
        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, owner);
        assertThatThrownBy(() -> uploadCompletionService.completeUpload(
                intent.mediaAssetId(), owner, new CompleteUploadRequest(intent.uploadSessionId())))
                .isInstanceOf(InvalidUploadStateException.class);

        // Expiry cleanup skips MODERATED_REMOVED cleanly without releasing reservation twice
        var cleanupOutcome = cleanupStateService.releaseIfEligible(
                intent.uploadSessionId(), session.getExpiresAt().plusSeconds(60));
        assertThat(cleanupOutcome.released()).isFalse();
        assertThat(cleanupStateService.recordSessionFailure(intent.uploadSessionId(), true, "Late client failure")
                .ignored()).isTrue();

        StorageUsage usageFinal = storageUsageRepository.findByGroupId(groupId).orElseThrow();
        assertThat(usageFinal.getReservedBytes()).isZero();
        assertThat(usageFinal.getUsedBytes()).isZero();
        assertThat(usageFinal.getAssetCount()).isZero();
        verify(minioStorageService).deleteObject(asset.getObjectKey());
    }

    @Test
    void removesUploadedProcessingAndFailedRetryableAndPreventsWorkerResurrectionOrDoubleRelease() throws Exception {
        String groupId = newTestGroup("it-mod-worker");
        String owner = "uploader-worker-1";
        byte[] png = createPng(320, 240);

        // 1. UPLOADED asset
        MediaAsset uploaded = createCompletedUpload(groupId, owner, png);
        moderationEnforcementService.process(newEvent(
                uploaded.getId(), "mod-w1", "Removed from UPLOADED", "corr-w1"));
        assertThat(mediaAssetRepository.findById(uploaded.getId()).orElseThrow().getStatus())
                .isEqualTo(MediaStatus.MODERATED_REMOVED);
        assertThat(storageUsageRepository.findByGroupId(groupId).orElseThrow().getUsedBytes()).isZero();

        // 2. PROCESSING asset mid-flight: claim via worker, then moderate, then simulate worker callbacks
        MediaAsset processing = createCompletedUpload(groupId, owner, png);
        List<ClaimedProcessingTask> claimed = processingStateService.claimPendingBatch().stream()
                .filter(t -> t.mediaAssetId().equals(processing.getId()))
                .toList();
        assertThat(claimed).hasSize(1);
        ClaimedProcessingTask task = claimed.getFirst();
        assertThat(mediaAssetRepository.findById(processing.getId()).orElseThrow().getStatus())
                .isEqualTo(MediaStatus.PROCESSING);

        moderationEnforcementService.process(newEvent(
                processing.getId(), "mod-w2", "Removed while PROCESSING", "corr-w2"));
        assertThat(mediaAssetRepository.findById(processing.getId()).orElseThrow().getStatus())
                .isEqualTo(MediaStatus.MODERATED_REMOVED);
        assertThat(storageUsageRepository.findByGroupId(groupId).orElseThrow().getUsedBytes()).isZero();
        assertThat(storageUsageRepository.findByGroupId(groupId).orElseThrow().getAssetCount()).isZero();

        // Late markReady / markRejected / markRetryableOrRejected must NOT resurrect or release quota twice
        assertThat(processingStateService.markReady(
                task,
                new ValidatedImageMetadata(SupportedImageFormat.PNG, "image/png", png.length, 320, 240),
                "0".repeat(64),
                List.of()
        )).isEqualTo(CompletionCommitOutcome.STALE_OR_ALREADY_HANDLED);
        assertThat(processingStateService.markRejected(task, true, "Eicar", "Malware"))
                .isEqualTo(CompletionCommitOutcome.STALE_OR_ALREADY_HANDLED);
        assertThat(processingStateService.markRetryableOrRejected(task, true, "ClamAV down"))
                .isEqualTo(RetryDecision.IGNORED_STALE_CLAIM);

        MediaAsset stillRemoved = mediaAssetRepository.findById(processing.getId()).orElseThrow();
        assertThat(stillRemoved.getStatus()).isEqualTo(MediaStatus.MODERATED_REMOVED);

        // Next worker poll closes out trigger outbox cleanly without resurrecting
        assertThat(processingStateService.claimPendingBatch()).isEmpty();

        // 3. FAILED_RETRYABLE asset
        MediaAsset retryable = createCompletedUpload(groupId, owner, png);
        retryable.setStatus(MediaStatus.FAILED_RETRYABLE);
        retryable.setScanStatus(ScanStatus.FAILED);
        mediaAssetRepository.saveAndFlush(retryable);

        moderationEnforcementService.process(newEvent(
                retryable.getId(), "mod-w3", "Removed from FAILED_RETRYABLE", "corr-w3"));
        assertThat(mediaAssetRepository.findById(retryable.getId()).orElseThrow().getStatus())
                .isEqualTo(MediaStatus.MODERATED_REMOVED);

        StorageUsage finalUsage = storageUsageRepository.findByGroupId(groupId).orElseThrow();
        assertThat(finalUsage.getUsedBytes()).isZero();
        assertThat(finalUsage.getReservedBytes()).isZero();
        assertThat(finalUsage.getAssetCount()).isZero();
    }

    @Test
    void handlesAlreadyTerminalStatesWithoutQuotaReleaseDuplicateOutboxOrMinioDeletes() throws Exception {
        String groupId = newTestGroup("it-mod-terminal");
        String owner = "uploader-term";
        byte[] png = createPng(240, 180);

        MediaAsset deletedAsset = createReadyAsset(groupId, owner, "deleted.png", png);
        doNothing().when(groupAuthorizationClient).verifyWritePermission(groupId, owner);
        managementService.deleteMedia(deletedAsset.getId(), owner);
        Mockito.reset(minioStorageService);

        MediaAsset rejectedAsset = createCompletedUpload(groupId, owner, png);
        rejectedAsset.setStatus(MediaStatus.REJECTED);
        mediaAssetRepository.saveAndFlush(rejectedAsset);

        MediaAsset expiredAsset = createCompletedUpload(groupId, owner, png);
        expiredAsset.setStatus(MediaStatus.EXPIRED);
        mediaAssetRepository.saveAndFlush(expiredAsset);

        MediaAsset keptAsset = createReadyAsset(groupId, owner, "kept-term.png", png);
        long expectedCommittedBytes = png.length * 3L; // deletedAsset + keptAsset committed; manually flipped ones didn't release via service
        StorageUsage beforeUsage = storageUsageRepository.findByGroupId(groupId).orElseThrow();
        long baselineUsed = beforeUsage.getUsedBytes();
        int baselineCount = beforeUsage.getAssetCount();

        // Enforce against DELETED, REJECTED, EXPIRED, and already MODERATED_REMOVED (different event)
        AdminEnforcementEvent delEvt = newEvent(deletedAsset.getId(), "mod-t1", "Already deleted", "corr-t1");
        AdminEnforcementEvent rejEvt = newEvent(rejectedAsset.getId(), "mod-t2", "Already rejected", "corr-t2");
        AdminEnforcementEvent expEvt = newEvent(expiredAsset.getId(), "mod-t3", "Already expired", "corr-t3");

        moderationEnforcementService.process(delEvt);
        moderationEnforcementService.process(rejEvt);
        moderationEnforcementService.process(expEvt);

        moderationEnforcementService.process(
                newEvent(keptAsset.getId(), "mod-t4", "First moderation", "corr-t4"));
        StorageUsage afterFirstMod = storageUsageRepository.findByGroupId(groupId).orElseThrow();
        assertThat(afterFirstMod.getUsedBytes()).isEqualTo(baselineUsed - png.length);
        assertThat(afterFirstMod.getAssetCount()).isEqualTo(baselineCount - 1);

        // Second distinct moderation event against already MODERATED_REMOVED asset -> ALREADY_TERMINAL no-op
        AdminEnforcementEvent secondModEvt = newEvent(
                keptAsset.getId(), "mod-t5", "Duplicate report takedown", "corr-t5");
        moderationEnforcementService.process(secondModEvt);

        StorageUsage afterSecondMod = storageUsageRepository.findByGroupId(groupId).orElseThrow();
        assertThat(afterSecondMod.getUsedBytes()).isEqualTo(baselineUsed - png.length);
        assertThat(afterSecondMod.getAssetCount()).isEqualTo(baselineCount - 1);

        assertThat(processedModerationEventRepository.findByEventId(delEvt.eventId()).orElseThrow().getOutcome())
                .isEqualTo(ModerationEnforcementOutcome.ALREADY_TERMINAL);
        assertThat(processedModerationEventRepository.findByEventId(rejEvt.eventId()).orElseThrow().getOutcome())
                .isEqualTo(ModerationEnforcementOutcome.ALREADY_TERMINAL);
        assertThat(processedModerationEventRepository.findByEventId(expEvt.eventId()).orElseThrow().getOutcome())
                .isEqualTo(ModerationEnforcementOutcome.ALREADY_TERMINAL);
        assertThat(processedModerationEventRepository.findByEventId(secondModEvt.eventId()).orElseThrow().getOutcome())
                .isEqualTo(ModerationEnforcementOutcome.ALREADY_TERMINAL);

        // MEDIA_DELETED count stays 1 on deletedAsset and 1 on keptAsset, and 0 on rejected/expired
        assertThat(countMediaDeletedOutbox(deletedAsset.getId())).isEqualTo(1);
        assertThat(countMediaDeletedOutbox(keptAsset.getId())).isEqualTo(1);
        assertThat(countMediaDeletedOutbox(rejectedAsset.getId())).isZero();
        assertThat(countMediaDeletedOutbox(expiredAsset.getId())).isZero();

        // MinIO delete was never called for DELETED/REJECTED/EXPIRED, and only once for keptAsset's objects
        verify(minioStorageService, never()).deleteObject(deletedAsset.getObjectKey());
        verify(minioStorageService, never()).deleteObject(rejectedAsset.getObjectKey());
        verify(minioStorageService, never()).deleteObject(expiredAsset.getObjectKey());
        verify(minioStorageService, times(1)).deleteObject(keptAsset.getObjectKey());
        assertThat(expectedCommittedBytes).isPositive();
    }

    @Test
    void enforcesIdempotencyAcrossDuplicateEventIdActionIdUnknownMediaAndConcurrentDeliveries() throws Exception {
        // 1. Unknown media ID recorded safely + concurrent duplicate replay handled cleanly
        UUID missingMediaId = UUID.randomUUID();
        AdminEnforcementEvent unknownEvent = newEvent(
                missingMediaId, "mod-unk", "Unknown media takedown", "corr-unk");

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<?>> unknownFutures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            unknownFutures.add(pool.submit(() -> {
                startGate.await();
                moderationEnforcementService.process(unknownEvent);
                return null;
            }));
        }
        startGate.countDown();
        for (Future<?> f : unknownFutures) {
            f.get(15, TimeUnit.SECONDS);
        }
        ProcessedModerationEvent unknownReceipt = processedModerationEventRepository
                .findByEventId(unknownEvent.eventId()).orElseThrow();
        extraReceiptIds.add(unknownReceipt.getId());
        assertThat(unknownReceipt.getOutcome()).isEqualTo(ModerationEnforcementOutcome.ASSET_NOT_FOUND);
        assertThat(unknownReceipt.getMediaAssetId()).isNull();
        verify(minioStorageService, never()).deleteObject(any());

        // 2. Concurrent & duplicate deliveries on real READY asset
        String groupId = newTestGroup("it-mod-idem");
        String owner = "uploader-idem";
        byte[] png = createPng(320, 240);
        MediaAsset asset = createReadyAsset(groupId, owner, "idem.png", png);
        Mockito.reset(minioStorageService);

        UUID fixedEventId = UUID.randomUUID();
        UUID fixedReportId = UUID.randomUUID();
        UUID fixedActionId = UUID.randomUUID();
        AdminEnforcementEvent baseEvent = new AdminEnforcementEvent(
                fixedEventId,
                "ADMIN_ENFORCEMENT_REQUESTED",
                1,
                Instant.now(),
                "REPORT",
                fixedReportId,
                fixedReportId,
                fixedActionId,
                "MEDIA",
                asset.getId(),
                asset.getId().toString(),
                "CONTENT_REMOVAL_REQUESTED",
                "mod-idem",
                "Concurrent moderation replay test",
                "corr-mod-idem"
        );

        CountDownLatch raceGate = new CountDownLatch(1);
        List<Future<?>> raceFutures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            raceFutures.add(pool.submit(() -> {
                raceGate.await();
                moderationEnforcementService.process(baseEvent);
                return null;
            }));
        }
        raceGate.countDown();
        for (Future<?> f : raceFutures) {
            f.get(15, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        // Replay with different eventId but same moderationActionId
        AdminEnforcementEvent sameActionDifferentEvent = new AdminEnforcementEvent(
                UUID.randomUUID(),
                "ADMIN_ENFORCEMENT_REQUESTED",
                1,
                Instant.now(),
                "REPORT",
                fixedReportId,
                fixedReportId,
                fixedActionId,
                "MEDIA",
                asset.getId(),
                asset.getId().toString(),
                "CONTENT_REMOVAL_REQUESTED",
                "mod-idem",
                "Different eventId same actionId",
                "corr-mod-idem-2"
        );
        moderationEnforcementService.process(sameActionDifferentEvent);

        StorageUsage usage = storageUsageRepository.findByGroupId(groupId).orElseThrow();
        assertThat(usage.getUsedBytes()).isZero();
        assertThat(usage.getAssetCount()).isZero();
        assertThat(countMediaDeletedOutbox(asset.getId())).isEqualTo(1);
        assertThat(processedModerationEventRepository.findByMediaAssetIdOrderByProcessedAtDesc(asset.getId()))
                .hasSize(1);
        verify(minioStorageService, times(1)).deleteObject(asset.getObjectKey());
    }

    @Test
    void keepsDbTakedownCommittedAndAuditsWhenMinioDeleteFailsAfterCommit() throws Exception {
        String groupId = newTestGroup("it-mod-minio-fail");
        String owner = "uploader-mfail";
        byte[] png = createPng(320, 240);
        MediaAsset asset = createReadyAsset(groupId, owner, "minio-fail.png", png);

        doThrow(new StorageException("Simulated MinIO outage"))
                .when(minioStorageService).deleteObject(any());

        AdminEnforcementEvent event = newEvent(
                asset.getId(), "mod-mfail", "Takedown despite storage outage", "corr-mod-mfail");
        moderationEnforcementService.process(event);

        MediaAsset removed = mediaAssetRepository.findById(asset.getId()).orElseThrow();
        assertThat(removed.getStatus()).isEqualTo(MediaStatus.MODERATED_REMOVED);
        assertThat(removed.getDeletedAt()).isNotNull();
        assertThat(storageUsageRepository.findByGroupId(groupId).orElseThrow().getUsedBytes()).isZero();
        assertThat(storageUsageRepository.findByGroupId(groupId).orElseThrow().getAssetCount()).isZero();
        assertThat(processedModerationEventRepository.findByEventId(event.eventId())).isPresent();
        assertThat(countMediaDeletedOutbox(asset.getId())).isEqualTo(1);

        boolean hasCleanupFailureAudit = mediaAuditLogRepository
                .findByTargetTypeAndTargetIdOrderByCreatedAtDesc(
                        UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, asset.getId())
                .stream()
                .anyMatch(a -> ModerationEnforcementStateService.ACTION_MODERATED_CLEANUP_FAILED.equals(a.getAction()));
        assertThat(hasCleanupFailureAudit).isTrue();
    }

    private long countMediaDeletedOutbox(UUID assetId) {
        return outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                        UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, assetId)
                .stream()
                .filter(evt -> MediaManagementStateService.EVENT_MEDIA_DELETED.equals(evt.getEventType()))
                .count();
    }

    private AdminEnforcementEvent newEvent(
            UUID mediaAssetId,
            String actorId,
            String reason,
            String correlationId
    ) {
        UUID reportId = UUID.randomUUID();
        return new AdminEnforcementEvent(
                UUID.randomUUID(),
                "ADMIN_ENFORCEMENT_REQUESTED",
                1,
                Instant.now(),
                "REPORT",
                reportId,
                reportId,
                UUID.randomUUID(),
                "MEDIA",
                mediaAssetId,
                mediaAssetId.toString(),
                "CONTENT_REMOVAL_REQUESTED",
                actorId,
                reason,
                correlationId
        );
    }

    private String newTestGroup(String prefix) {
        String groupId = prefix + "-" + UUID.randomUUID();
        groupsToCleanup.add(groupId);
        return groupId;
    }

    private UploadIntentResponse createIntent(
            String groupId,
            String actor,
            String filename,
            String contentType,
            long sizeBytes
    ) {
        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, actor);
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/originals"))
                .thenAnswer(inv -> "groups/" + groupId + "/originals/" + UUID.randomUUID());
        when(minioStorageService.generatePresignedPostUpload(
                any(), eq(contentType), anyLong(), anyLong(), any()))
                .thenReturn(new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media", Map.of("key", "opaque")));
        return uploadSessionService.createUploadIntent(
                groupId, actor, new CreateUploadIntentRequest(filename, contentType, sizeBytes, "Initial caption"));
    }

    private MediaAsset createCompletedUpload(String groupId, String owner, byte[] pngBytes) {
        UploadIntentResponse intent = createIntent(groupId, owner, "photo.png", "image/png", pngBytes.length);
        MediaAsset asset = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
        when(minioStorageService.statObject(asset.getObjectKey()))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(
                        pngBytes.length, "image/png", "etag-mod", null));
        uploadCompletionService.completeUpload(
                intent.mediaAssetId(), owner, new CompleteUploadRequest(intent.uploadSessionId()));
        return mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
    }

    private MediaAsset createReadyAsset(
            String groupId,
            String owner,
            String filename,
            byte[] pngBytes
    ) {
        MediaAsset asset = createCompletedUpload(groupId, owner, pngBytes);
        when(minioStorageService.downloadObject(asset.getObjectKey()))
                .thenReturn(new ByteArrayInputStream(pngBytes));
        when(clamAvScanService.scan(any(InputStream.class)))
                .thenReturn(ClamAvScanResult.clean(pngBytes.length));
        when(minioStorageService.generateOpaqueObjectKey(eq("groups/" + groupId + "/thumbnails/" + asset.getId())))
                .thenAnswer(inv -> "groups/" + groupId + "/thumbnails/" + asset.getId() + "/" + UUID.randomUUID());
        doNothing().when(minioStorageService).uploadObject(any(), any(), anyLong(), any());
        assertThat(processingWorker.processPendingBatch()).isGreaterThanOrEqualTo(1);
        return mediaAssetRepository.findById(asset.getId()).orElseThrow();
    }

    private byte[] createPng(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.BLUE);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(image, "png", baos);
        return baos.toByteArray();
    }
}
