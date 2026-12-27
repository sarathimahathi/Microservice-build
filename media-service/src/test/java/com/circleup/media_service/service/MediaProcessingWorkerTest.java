package com.circleup.media_service.service;

import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.service.MediaProcessingStateService.ClaimedProcessingTask;
import com.circleup.media_service.service.MediaProcessingStateService.CompletionCommitOutcome;
import com.circleup.media_service.service.MediaProcessingStateService.RetryDecision;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MediaProcessingWorkerTest {

    @Mock
    private MediaProcessingStateService stateService;
    @Mock
    private MinioStorageService minioStorageService;
    @Mock
    private ClamAvScanService clamAvScanService;

    private ImageValidationService imageValidationService;
    private ThumbnailGenerationService thumbnailGenerationService;
    private MediaProcessingWorker worker;

    @BeforeEach
    void setUp() {
        imageValidationService = new ImageValidationService();
        thumbnailGenerationService = new ThumbnailGenerationService();
        worker = new MediaProcessingWorker(
                stateService,
                minioStorageService,
                imageValidationService,
                clamAvScanService,
                thumbnailGenerationService
        );
        lenient().when(minioStorageService.getBucketName()).thenReturn("circleup-media");
    }

    @Test
    void processesValidImageToReadyAndPreservesOriginalObject() throws Exception {
        byte[] png = createPng(800, 400);
        ClaimedProcessingTask task = sampleTask("photo.png", "image/png", png.length);

        when(minioStorageService.downloadObject(task.objectKey())).thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class))).thenReturn(ClamAvScanResult.clean(12));
        when(minioStorageService.generateOpaqueObjectKey("groups/group-1/thumbnails/" + task.mediaAssetId()))
                .thenReturn("groups/group-1/thumbnails/s", "groups/group-1/thumbnails/m", "groups/group-1/thumbnails/l");
        when(stateService.markReady(eq(task), any(), anyString(), anyList()))
                .thenReturn(CompletionCommitOutcome.COMMITTED);

        worker.processClaimedTask(task);

        verify(stateService).markReady(eq(task), any(), anyString(), anyList());
        verify(minioStorageService, never()).deleteObject(task.objectKey());
    }

    @Test
    void rejectsCorruptImageWithoutScanningAndDeletesCommittedOriginalPostCommit() {
        byte[] corrupt = "not-a-valid-png".getBytes();
        ClaimedProcessingTask task = sampleTask("bad.png", "image/png", corrupt.length);

        when(minioStorageService.downloadObject(task.objectKey())).thenReturn(new ByteArrayInputStream(corrupt));
        when(stateService.markRejected(eq(task), eq(false), eq(null), anyString()))
                .thenReturn(CompletionCommitOutcome.COMMITTED);

        worker.processClaimedTask(task);

        verify(stateService).markRejected(eq(task), eq(false), eq(null), anyString());
        verifyNoInteractions(clamAvScanService);
        verify(minioStorageService).deleteObject(task.objectKey());
    }

    @Test
    void rejectsInfectedMediaWithoutGeneratingThumbnailsAndDeletesOriginalPostCommit() throws Exception {
        byte[] png = createPng(100, 100);
        ClaimedProcessingTask task = sampleTask("virus.png", "image/png", png.length);

        when(minioStorageService.downloadObject(task.objectKey())).thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class)))
                .thenReturn(ClamAvScanResult.infected("Test-Signature", 8));
        when(stateService.markRejected(eq(task), eq(true), eq("Test-Signature"), anyString()))
                .thenReturn(CompletionCommitOutcome.COMMITTED);

        worker.processClaimedTask(task);

        verify(stateService).markRejected(eq(task), eq(true), eq("Test-Signature"), anyString());
        verify(minioStorageService, never()).uploadObject(anyString(), any(), anyLong(), anyString());
        verify(minioStorageService).deleteObject(task.objectKey());
    }

    @Test
    void schedulesRetryWhenClamAvFailsAndLeavesOriginalIntact() throws Exception {
        byte[] png = createPng(100, 100);
        ClaimedProcessingTask task = sampleTask("scan-error.png", "image/png", png.length);

        when(minioStorageService.downloadObject(task.objectKey())).thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class)))
                .thenReturn(ClamAvScanResult.error("Connection refused", 5));
        when(stateService.markRetryableOrRejected(eq(task), eq(true), anyString()))
                .thenReturn(RetryDecision.RETRY_SCHEDULED);

        worker.processClaimedTask(task);

        verify(stateService).markRetryableOrRejected(eq(task), eq(true), anyString());
        verify(minioStorageService, never()).uploadObject(anyString(), any(), anyLong(), anyString());
        verify(minioStorageService, never()).deleteObject(task.objectKey());
    }

    @Test
    void deletesOriginalWhenRetryBudgetExhaustedAndRecordsAuditOnMinioCleanupFailure() throws Exception {
        byte[] png = createPng(100, 100);
        ClaimedProcessingTask task = sampleTask("exhausted.png", "image/png", png.length);

        when(minioStorageService.downloadObject(task.objectKey())).thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class)))
                .thenReturn(ClamAvScanResult.error("Connection refused", 5));
        when(stateService.markRetryableOrRejected(eq(task), eq(true), anyString()))
                .thenReturn(RetryDecision.RETRIES_EXHAUSTED_REJECTED);
        doThrow(new StorageException("MinIO delete failed"))
                .when(minioStorageService).deleteObject(task.objectKey());

        worker.processClaimedTask(task);

        verify(minioStorageService).deleteObject(task.objectKey());
        verify(stateService).recordRejectedObjectCleanupFailure(task.mediaAssetId(), "StorageException");
    }

    @Test
    void doesNotDeleteOriginalWhenRejectionCommitIsStale() {
        byte[] corrupt = "not-a-valid-png".getBytes();
        ClaimedProcessingTask task = sampleTask("stale.png", "image/png", corrupt.length);

        when(minioStorageService.downloadObject(task.objectKey())).thenReturn(new ByteArrayInputStream(corrupt));
        when(stateService.markRejected(eq(task), eq(false), eq(null), anyString()))
                .thenReturn(CompletionCommitOutcome.STALE_OR_ALREADY_HANDLED);

        worker.processClaimedTask(task);

        verify(minioStorageService, never()).deleteObject(anyString());
    }

    @Test
    void cleansUpPartiallyUploadedThumbnailsWhenStorageUploadFails() throws Exception {
        byte[] png = createPng(400, 200);
        ClaimedProcessingTask task = sampleTask("partial.png", "image/png", png.length);

        when(minioStorageService.downloadObject(task.objectKey())).thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class))).thenReturn(ClamAvScanResult.clean(5));
        when(minioStorageService.generateOpaqueObjectKey("groups/group-1/thumbnails/" + task.mediaAssetId()))
                .thenReturn("groups/group-1/thumbnails/t1", "groups/group-1/thumbnails/t2");
        doNothing()
                .doThrow(new StorageException("MinIO write failed"))
                .when(minioStorageService).uploadObject(anyString(), any(InputStream.class), anyLong(), anyString());

        worker.processClaimedTask(task);

        verify(minioStorageService).deleteObject("groups/group-1/thumbnails/t1");
        verify(minioStorageService, never()).deleteObject(task.objectKey());
        verify(stateService).markRetryableOrRejected(eq(task), eq(false), anyString());
    }

    @Test
    void cleansUpDuplicateThumbnailsWhenCommitReportsStaleOrAlreadyHandled() throws Exception {
        byte[] png = createPng(400, 200);
        ClaimedProcessingTask task = sampleTask("dup.png", "image/png", png.length);

        when(minioStorageService.downloadObject(task.objectKey())).thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class))).thenReturn(ClamAvScanResult.clean(5));
        when(minioStorageService.generateOpaqueObjectKey("groups/group-1/thumbnails/" + task.mediaAssetId()))
                .thenReturn("groups/group-1/thumbnails/t1", "groups/group-1/thumbnails/t2", "groups/group-1/thumbnails/t3");
        when(stateService.markReady(eq(task), any(), anyString(), anyList()))
                .thenReturn(CompletionCommitOutcome.STALE_OR_ALREADY_HANDLED);

        worker.processClaimedTask(task);

        verify(minioStorageService).deleteObject("groups/group-1/thumbnails/t1");
        verify(minioStorageService).deleteObject("groups/group-1/thumbnails/t2");
        verify(minioStorageService).deleteObject("groups/group-1/thumbnails/t3");
        verify(minioStorageService, never()).deleteObject(task.objectKey());
    }

    @Test
    void cleansUpUploadedThumbnailsWhenFinalDbCommitThrows() throws Exception {
        byte[] png = createPng(400, 200);
        ClaimedProcessingTask task = sampleTask("db-fail.png", "image/png", png.length);

        when(minioStorageService.downloadObject(task.objectKey())).thenReturn(new ByteArrayInputStream(png));
        when(clamAvScanService.scan(any(InputStream.class))).thenReturn(ClamAvScanResult.clean(5));
        when(minioStorageService.generateOpaqueObjectKey("groups/group-1/thumbnails/" + task.mediaAssetId()))
                .thenReturn("groups/group-1/thumbnails/t1", "groups/group-1/thumbnails/t2", "groups/group-1/thumbnails/t3");
        doThrow(new RuntimeException("Simulated DB commit failure"))
                .when(stateService).markReady(eq(task), any(), anyString(), anyList());

        worker.processClaimedTask(task);

        verify(minioStorageService).deleteObject("groups/group-1/thumbnails/t1");
        verify(minioStorageService).deleteObject("groups/group-1/thumbnails/t2");
        verify(minioStorageService).deleteObject("groups/group-1/thumbnails/t3");
        verify(minioStorageService, never()).deleteObject(task.objectKey());
        verify(stateService).markRetryableOrRejected(eq(task), anyBoolean(), anyString());
    }

    private ClaimedProcessingTask sampleTask(String filename, String contentType, long size) {
        UUID mediaId = UUID.randomUUID();
        return new ClaimedProcessingTask(
                UUID.randomUUID(),
                UUID.randomUUID(),
                mediaId,
                "group-1",
                "groups/group-1/originals/" + mediaId,
                "circleup-media",
                filename,
                contentType,
                size,
                null
        );
    }

    private byte[] createPng(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.BLUE);
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
