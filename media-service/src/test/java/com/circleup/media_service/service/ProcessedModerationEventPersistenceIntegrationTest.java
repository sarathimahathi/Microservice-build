package com.circleup.media_service.service;

import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.ModerationEnforcementOutcome;
import com.circleup.media_service.entity.ProcessedModerationEvent;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.ProcessedModerationEventRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class ProcessedModerationEventPersistenceIntegrationTest {

    @Autowired
    private ProcessedModerationEventRepository processedModerationEventRepository;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<UUID> createdReceiptIds = new java.util.ArrayList<>();
    private final List<UUID> createdAssetIds = new java.util.ArrayList<>();

    @AfterEach
    void cleanUp() {
        if (!createdReceiptIds.isEmpty()) {
            processedModerationEventRepository.deleteAllById(createdReceiptIds);
            createdReceiptIds.clear();
        }
        if (!createdAssetIds.isEmpty()) {
            mediaAssetRepository.deleteAllById(createdAssetIds);
            createdAssetIds.clear();
        }
    }

    @Test
    void flywayV3SupportsModeratedRemovedStatusAndIdempotencyLookups() {
        List<String> versions = jdbcTemplate.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success = true ORDER BY installed_rank",
                String.class
        );
        assertThat(versions).contains("1", "2", "3");

        MediaAsset asset = new MediaAsset();
        asset.setGroupId("grp-v3-status-check");
        asset.setUploadedBy("uploader-1");
        asset.setObjectKey("groups/grp-v3-status-check/" + UUID.randomUUID());
        asset.setBucketName("circleup-media");
        asset.setOriginalFilename("removed.png");
        asset.setContentType("image/png");
        asset.setSizeBytes(512L);
        asset.setStatus(MediaStatus.MODERATED_REMOVED);
        asset.setDeletedAt(Instant.now());
        MediaAsset savedAsset = mediaAssetRepository.saveAndFlush(asset);
        createdAssetIds.add(savedAsset.getId());
        assertThat(savedAsset.getStatus()).isEqualTo(MediaStatus.MODERATED_REMOVED);

        UUID eventId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        UUID unknownAssetId = UUID.randomUUID();

        ProcessedModerationEvent unknownMediaReceipt = new ProcessedModerationEvent();
        unknownMediaReceipt.setEventId(eventId);
        unknownMediaReceipt.setModerationActionId(actionId);
        unknownMediaReceipt.setReportId(reportId);
        unknownMediaReceipt.setTargetMediaId(unknownAssetId.toString());
        unknownMediaReceipt.setMediaAssetId(null);
        unknownMediaReceipt.setActorId("admin-1");
        unknownMediaReceipt.setEnforcementInstruction("CONTENT_REMOVAL_REQUESTED");
        unknownMediaReceipt.setOutcome(ModerationEnforcementOutcome.ASSET_NOT_FOUND);
        unknownMediaReceipt.setCorrelationId("corr-v3-1");
        ProcessedModerationEvent savedReceipt = processedModerationEventRepository.saveAndFlush(unknownMediaReceipt);
        createdReceiptIds.add(savedReceipt.getId());

        assertThat(processedModerationEventRepository.existsByEventId(eventId)).isTrue();
        assertThat(processedModerationEventRepository.findByEventId(eventId)).isPresent();
        assertThat(processedModerationEventRepository.existsByModerationActionId(actionId)).isTrue();
        assertThat(processedModerationEventRepository.findByModerationActionId(actionId)).isPresent();

        ProcessedModerationEvent linkedReceipt = new ProcessedModerationEvent();
        linkedReceipt.setEventId(UUID.randomUUID());
        linkedReceipt.setModerationActionId(UUID.randomUUID());
        linkedReceipt.setReportId(reportId);
        linkedReceipt.setTargetMediaId(savedAsset.getId().toString());
        linkedReceipt.setMediaAssetId(savedAsset.getId());
        linkedReceipt.setActorId("admin-1");
        linkedReceipt.setEnforcementInstruction("CONTENT_REMOVAL_REQUESTED");
        linkedReceipt.setOutcome(ModerationEnforcementOutcome.REMOVED);
        linkedReceipt.setCorrelationId("corr-v3-2");
        ProcessedModerationEvent savedLinked = processedModerationEventRepository.saveAndFlush(linkedReceipt);
        createdReceiptIds.add(savedLinked.getId());
        assertThat(processedModerationEventRepository.findByMediaAssetIdOrderByProcessedAtDesc(savedAsset.getId()))
                .extracting(ProcessedModerationEvent::getId)
                .containsExactly(savedLinked.getId());

        ProcessedModerationEvent duplicateEvent = new ProcessedModerationEvent();
        duplicateEvent.setEventId(eventId);
        duplicateEvent.setModerationActionId(UUID.randomUUID());
        duplicateEvent.setReportId(reportId);
        duplicateEvent.setTargetMediaId(unknownAssetId.toString());
        duplicateEvent.setActorId("admin-1");
        duplicateEvent.setEnforcementInstruction("CONTENT_REMOVAL_REQUESTED");
        duplicateEvent.setOutcome(ModerationEnforcementOutcome.ASSET_NOT_FOUND);
        assertThatThrownBy(() -> processedModerationEventRepository.saveAndFlush(duplicateEvent))
                .isInstanceOf(DataIntegrityViolationException.class);

        ProcessedModerationEvent duplicateAction = new ProcessedModerationEvent();
        duplicateAction.setEventId(UUID.randomUUID());
        duplicateAction.setModerationActionId(actionId);
        duplicateAction.setReportId(reportId);
        duplicateAction.setTargetMediaId(unknownAssetId.toString());
        duplicateAction.setActorId("admin-1");
        duplicateAction.setEnforcementInstruction("CONTENT_REMOVAL_REQUESTED");
        duplicateAction.setOutcome(ModerationEnforcementOutcome.ASSET_NOT_FOUND);
        assertThatThrownBy(() -> processedModerationEventRepository.saveAndFlush(duplicateAction))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
