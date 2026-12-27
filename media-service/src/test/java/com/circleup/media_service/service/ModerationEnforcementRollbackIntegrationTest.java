package com.circleup.media_service.service;

import com.circleup.media_service.dto.AddAlbumItemRequest;
import com.circleup.media_service.dto.AlbumResponse;
import com.circleup.media_service.dto.CompleteUploadRequest;
import com.circleup.media_service.dto.CreateAlbumRequest;
import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.StorageUsageResponse;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.Album;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.ModerationEnforcementOutcome;
import com.circleup.media_service.entity.ProcessedModerationEvent;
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
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
        "spring.datasource.hikari.maximum-pool-size=4"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ModerationEnforcementRollbackIntegrationTest {

    @Autowired
    private ModerationEnforcementService moderationEnforcementService;

    @Autowired
    private ModerationEnforcementStateService moderationEnforcementStateService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UploadSessionService uploadSessionService;

    @Autowired
    private UploadCompletionService uploadCompletionService;

    @Autowired
    private MediaProcessingWorker processingWorker;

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

    @MockitoSpyBean
    private ProcessedModerationEventRepository processedModerationEventRepository;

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
        Mockito.reset(
                groupAuthorizationClient,
                minioStorageService,
                clamAvScanService,
                processedModerationEventRepository
        );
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
    void rollsBackAssetStatusQuotaAlbumsAuditAndOutboxWhenReceiptPersistenceFails() throws Exception {
        String groupId = "it-mod-rb-" + UUID.randomUUID();
        groupsToCleanup.add(groupId);
        String owner = "uploader-rb-1";
        byte[] png = createPng(320, 240);

        doNothing().when(groupAuthorizationClient).verifyReadPermission(groupId, owner);
        doNothing().when(groupAuthorizationClient).verifyWritePermission(groupId, owner);
        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, owner);

        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey(eq("groups/" + groupId + "/originals")))
                .thenAnswer(inv -> "groups/" + groupId + "/originals/" + UUID.randomUUID());
        when(minioStorageService.generatePresignedPostUpload(
                any(), eq("image/png"), anyLong(), anyLong(), any()))
                .thenReturn(new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media", Map.of("key", "opaque")));

        UploadIntentResponse intent = uploadSessionService.createUploadIntent(
                groupId, owner, new CreateUploadIntentRequest("rb.png", "image/png", (long) png.length, "Rollback caption"));
        MediaAsset pending = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
        when(minioStorageService.statObject(pending.getObjectKey()))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(
                        png.length, "image/png", "etag-rb", null));
        uploadCompletionService.completeUpload(
                intent.mediaAssetId(), owner, new CompleteUploadRequest(intent.uploadSessionId()));

        when(minioStorageService.downloadObject(pending.getObjectKey()))
                .thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class)))
                .thenReturn(ClamAvScanResult.clean(png.length));
        when(minioStorageService.generateOpaqueObjectKey(
                eq("groups/" + groupId + "/thumbnails/" + pending.getId())))
                .thenAnswer(inv -> "groups/" + groupId + "/thumbnails/" + pending.getId() + "/" + UUID.randomUUID());
        doNothing().when(minioStorageService).uploadObject(any(), any(), anyLong(), any());
        assertThat(processingWorker.processPendingBatch()).isGreaterThanOrEqualTo(1);

        MediaAsset readyAsset = mediaAssetRepository.findById(pending.getId()).orElseThrow();
        AlbumResponse albumResp = albumService.createAlbum(
                groupId, owner, new CreateAlbumRequest("Rollback Mod Album", "Intact"));
        albumService.addMediaToAlbum(albumResp.albumId(), owner, new AddAlbumItemRequest(readyAsset.getId()));
        Album album = albumRepository.findById(albumResp.albumId()).orElseThrow();
        album.setCoverMedia(readyAsset);
        albumRepository.saveAndFlush(album);

        Mockito.reset(minioStorageService);

        doThrow(new DataAccessResourceFailureException("Simulated receipt failure"))
                .when(processedModerationEventRepository).saveAndFlush(any(ProcessedModerationEvent.class));

        UUID reportId = UUID.randomUUID();
        AdminEnforcementEvent event = new AdminEnforcementEvent(
                UUID.randomUUID(),
                "ADMIN_ENFORCEMENT_REQUESTED",
                1,
                Instant.now(),
                "REPORT",
                reportId,
                reportId,
                UUID.randomUUID(),
                "MEDIA",
                readyAsset.getId(),
                readyAsset.getId().toString(),
                "CONTENT_REMOVAL_REQUESTED",
                "mod-rb-1",
                "Rollback atomicity test",
                "corr-mod-rb"
        );

        assertThatThrownBy(() -> moderationEnforcementService.process(event))
                .isInstanceOf(DataAccessResourceFailureException.class);

        MediaAsset intact = mediaAssetRepository.findById(readyAsset.getId()).orElseThrow();
        assertThat(intact.getStatus()).isEqualTo(MediaStatus.READY);
        assertThat(intact.getDeletedAt()).isNull();

        StorageUsageResponse usage = storageQuotaService.getGroupStorageUsage(groupId, owner);
        assertThat(usage.usedBytes()).isEqualTo(png.length);
        assertThat(usage.assetCount()).isEqualTo(1);

        Album intactAlbum = albumRepository.findById(albumResp.albumId()).orElseThrow();
        assertThat(intactAlbum.getCoverMedia()).isNotNull();
        assertThat(albumService.getAlbumDetails(albumResp.albumId(), owner, 0, 20).items()).hasSize(1);

        assertThat(outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                        UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, readyAsset.getId())
                .stream()
                .filter(evt -> MediaManagementStateService.EVENT_MEDIA_DELETED.equals(evt.getEventType()))
                .count()).isZero();
        assertThat(mediaAuditLogRepository
                .findByTargetTypeAndTargetIdOrderByCreatedAtDesc(
                        UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, readyAsset.getId())
                .stream()
                .filter(a -> ModerationEnforcementStateService.ACTION_MEDIA_MODERATED_REMOVED.equals(a.getAction()))
                .count()).isZero();

        verify(minioStorageService, never()).deleteObject(any());
    }

    @Test
    void recoversFromGenuineUniqueConstraintConflictAndRollsBackDuplicateEnforcement() throws Exception {
        String groupId = "it-mod-23505-" + UUID.randomUUID();
        groupsToCleanup.add(groupId);
        String owner = "uploader-23505";
        byte[] png = createPng(320, 240);
        ReadyAlbumFixture fixture = createReadyAssetInAlbum(groupId, owner, png);

        UUID committedEventId = UUID.randomUUID();
        UUID committedActionId = UUID.randomUUID();
        UUID committedReportId = UUID.randomUUID();
        UUID concurrentReceiptId = UUID.randomUUID();

        // Simulate another worker committing (committedEventId, committedActionId) in a separate transaction
        // right after enforceRemoval passes its post-lock duplicate check and before saveAndFlush(receipt).
        AtomicInteger actionChecks = new AtomicInteger();
        doAnswer(inv -> {
            if (actionChecks.incrementAndGet() == 2) {
                commitConcurrentReceiptInNewTransaction(
                        concurrentReceiptId, committedEventId, committedActionId, committedReportId);
            }
            return false;
        }).when(processedModerationEventRepository).existsByModerationActionId(committedActionId);

        AdminEnforcementEvent duplicateEvent = new AdminEnforcementEvent(
                committedEventId,
                "ADMIN_ENFORCEMENT_REQUESTED",
                1,
                Instant.now(),
                "REPORT",
                committedReportId,
                committedReportId,
                committedActionId,
                "MEDIA",
                fixture.readyAsset().getId(),
                fixture.readyAsset().getId().toString(),
                "CONTENT_REMOVAL_REQUESTED",
                "mod-race-loser",
                "Simulated concurrent duplicate hitting 23505",
                "corr-23505"
        );

        assertThatCode(() -> moderationEnforcementService.process(duplicateEvent)).doesNotThrowAnyException();

        // Confirm genuine insert attempt ran AND unstubbed isAlreadyProcessed query executed after rollback
        verify(processedModerationEventRepository, times(1)).saveAndFlush(
                argThat(r -> r != null && fixture.readyAsset().getId().equals(r.getMediaAssetId())));
        verify(processedModerationEventRepository, times(3)).existsByEventId(committedEventId);

        assertAssetAlbumQuotaAndOutboxIntact(groupId, owner, fixture.readyAsset().getId(), fixture.albumId(), png.length);
    }

    @Test
    void allowsRequiresNewLookupAndCleanupAuditFromOuterTransactionAfterInnerConflict() throws Exception {
        String groupId = "it-mod-outer-tx-" + UUID.randomUUID();
        groupsToCleanup.add(groupId);
        String owner = "uploader-outer";
        byte[] png = createPng(320, 240);
        ReadyAlbumFixture fixture = createReadyAssetInAlbum(groupId, owner, png);

        UUID committedEventId = UUID.randomUUID();
        UUID committedActionId = UUID.randomUUID();
        UUID committedReportId = UUID.randomUUID();
        UUID concurrentReceiptId = UUID.randomUUID();

        AtomicInteger actionChecks = new AtomicInteger();
        doAnswer(inv -> {
            if (actionChecks.incrementAndGet() == 2) {
                commitConcurrentReceiptInNewTransaction(
                        concurrentReceiptId, committedEventId, committedActionId, committedReportId);
            }
            return false;
        }).when(processedModerationEventRepository).existsByModerationActionId(committedActionId);

        AdminEnforcementEvent duplicateEvent = new AdminEnforcementEvent(
                committedEventId,
                "ADMIN_ENFORCEMENT_REQUESTED",
                1,
                Instant.now(),
                "REPORT",
                committedReportId,
                committedReportId,
                committedActionId,
                "MEDIA",
                fixture.readyAsset().getId(),
                fixture.readyAsset().getId().toString(),
                "CONTENT_REMOVAL_REQUESTED",
                "mod-outer-loser",
                "Outer transaction invocation test",
                "corr-outer-tx"
        );

        // With Propagation.REQUIRES_NEW on isAlreadyProcessed and recordCleanupFailure:
        // - Inner enforceRemoval hits PostgreSQL 23505 and marks outer tx rollbackOnly (25P02 aborted SQL state).
        // - process(...) catches DataIntegrityViolationException and isAlreadyProcessed runs in REQUIRES_NEW
        //   without throwing PSQLException 25P02.
        // - recordCleanupFailure also commits in REQUIRES_NEW despite rollback-only outer tx.
        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(outerStatus -> {
            assertThatCode(() -> moderationEnforcementService.process(duplicateEvent))
                    .doesNotThrowAnyException();
            assertThat(outerStatus.isRollbackOnly()).isTrue();
            assertThatCode(() -> moderationEnforcementStateService.recordCleanupFailure(
                    duplicateEvent, fixture.readyAsset().getId(), 1, "StorageException"))
                    .doesNotThrowAnyException();
        })).isInstanceOf(UnexpectedRollbackException.class);

        verify(processedModerationEventRepository, times(3)).existsByEventId(committedEventId);
        assertAssetAlbumQuotaAndOutboxIntact(groupId, owner, fixture.readyAsset().getId(), fixture.albumId(), png.length);

        boolean cleanupAuditCommitted = mediaAuditLogRepository
                .findByTargetTypeAndTargetIdOrderByCreatedAtDesc(
                        UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, fixture.readyAsset().getId())
                .stream()
                .anyMatch(a -> ModerationEnforcementStateService.ACTION_MODERATED_CLEANUP_FAILED.equals(a.getAction()));
        assertThat(cleanupAuditCommitted).isTrue();
    }

    private void commitConcurrentReceiptInNewTransaction(
            UUID receiptId,
            UUID eventId,
            UUID actionId,
            UUID reportId
    ) {
        TransactionTemplate requiresNew = new TransactionTemplate(transactionTemplate.getTransactionManager());
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        requiresNew.executeWithoutResult(status -> jdbcTemplate.update(
                """
                INSERT INTO processed_moderation_events (
                    id, event_id, moderation_action_id, report_id, target_media_id,
                    media_asset_id, actor_id, enforcement_instruction, outcome, correlation_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                receiptId,
                eventId,
                actionId,
                reportId,
                UUID.randomUUID().toString(),
                null,
                "mod-concurrent-winner",
                "CONTENT_REMOVAL_REQUESTED",
                ModerationEnforcementOutcome.ASSET_NOT_FOUND.name(),
                "corr-concurrent-winner"
        ));
        extraReceiptIds.add(receiptId);
    }

    private ReadyAlbumFixture createReadyAssetInAlbum(String groupId, String owner, byte[] png) {
        doNothing().when(groupAuthorizationClient).verifyReadPermission(groupId, owner);
        doNothing().when(groupAuthorizationClient).verifyWritePermission(groupId, owner);
        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, owner);

        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey(eq("groups/" + groupId + "/originals")))
                .thenAnswer(inv -> "groups/" + groupId + "/originals/" + UUID.randomUUID());
        when(minioStorageService.generatePresignedPostUpload(
                any(), eq("image/png"), anyLong(), anyLong(), any()))
                .thenReturn(new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media", Map.of("key", "opaque")));

        UploadIntentResponse intent = uploadSessionService.createUploadIntent(
                groupId, owner, new CreateUploadIntentRequest("rb2.png", "image/png", (long) png.length, "Rollback caption"));
        MediaAsset pending = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
        when(minioStorageService.statObject(pending.getObjectKey()))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(
                        png.length, "image/png", "etag-rb2", null));
        uploadCompletionService.completeUpload(
                intent.mediaAssetId(), owner, new CompleteUploadRequest(intent.uploadSessionId()));

        when(minioStorageService.downloadObject(pending.getObjectKey()))
                .thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class)))
                .thenReturn(ClamAvScanResult.clean(png.length));
        when(minioStorageService.generateOpaqueObjectKey(
                eq("groups/" + groupId + "/thumbnails/" + pending.getId())))
                .thenAnswer(inv -> "groups/" + groupId + "/thumbnails/" + pending.getId() + "/" + UUID.randomUUID());
        doNothing().when(minioStorageService).uploadObject(any(), any(), anyLong(), any());
        assertThat(processingWorker.processPendingBatch()).isGreaterThanOrEqualTo(1);

        MediaAsset readyAsset = mediaAssetRepository.findById(pending.getId()).orElseThrow();
        AlbumResponse albumResp = albumService.createAlbum(
                groupId, owner, new CreateAlbumRequest("Rollback Mod Album " + UUID.randomUUID(), "Intact"));
        albumService.addMediaToAlbum(albumResp.albumId(), owner, new AddAlbumItemRequest(readyAsset.getId()));
        Album album = albumRepository.findById(albumResp.albumId()).orElseThrow();
        album.setCoverMedia(readyAsset);
        albumRepository.saveAndFlush(album);
        Mockito.reset(minioStorageService);

        return new ReadyAlbumFixture(readyAsset, albumResp.albumId());
    }

    private void assertAssetAlbumQuotaAndOutboxIntact(
            String groupId,
            String owner,
            UUID assetId,
            UUID albumId,
            long expectedSizeBytes
    ) {
        MediaAsset intact = mediaAssetRepository.findById(assetId).orElseThrow();
        assertThat(intact.getStatus()).isEqualTo(MediaStatus.READY);
        assertThat(intact.getDeletedAt()).isNull();

        StorageUsageResponse usage = storageQuotaService.getGroupStorageUsage(groupId, owner);
        assertThat(usage.usedBytes()).isEqualTo(expectedSizeBytes);
        assertThat(usage.assetCount()).isEqualTo(1);

        Album intactAlbum = albumRepository.findById(albumId).orElseThrow();
        assertThat(intactAlbum.getCoverMedia()).isNotNull();
        assertThat(albumService.getAlbumDetails(albumId, owner, 0, 20).items()).hasSize(1);

        assertThat(outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                        UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, assetId)
                .stream()
                .filter(evt -> MediaManagementStateService.EVENT_MEDIA_DELETED.equals(evt.getEventType()))
                .count()).isZero();
        assertThat(mediaAuditLogRepository
                .findByTargetTypeAndTargetIdOrderByCreatedAtDesc(
                        UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, assetId)
                .stream()
                .filter(a -> ModerationEnforcementStateService.ACTION_MEDIA_MODERATED_REMOVED.equals(a.getAction()))
                .count()).isZero();

        verify(minioStorageService, never()).deleteObject(any());
    }

    private record ReadyAlbumFixture(MediaAsset readyAsset, UUID albumId) {
    }

    private byte[] createPng(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.GREEN);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(image, "png", baos);
        return baos.toByteArray();
    }
}
