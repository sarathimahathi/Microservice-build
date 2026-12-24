package com.circleup.media_service.service;

import com.circleup.media_service.config.CorrelationIdSupport;
import com.circleup.media_service.exception.InvalidImageException;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.service.MediaProcessingStateService.ClaimedProcessingTask;
import com.circleup.media_service.service.MediaProcessingStateService.CompletionCommitOutcome;
import com.circleup.media_service.service.MediaProcessingStateService.RetryDecision;
import com.circleup.media_service.service.MediaProcessingStateService.UploadedThumbnailRecord;
import com.circleup.media_service.service.ThumbnailGenerationService.GeneratedThumbnail;
import com.circleup.media_service.service.ThumbnailGenerationService.ThumbnailGenerationException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Executes post-upload media validation, ClamAV malware scanning, thumbnail generation,
 * and private thumbnail storage outside of database transactions, coordinating state
 * updates through {@link MediaProcessingStateService}.
 */
@Service
public class MediaProcessingWorker {

    private static final Logger log = LoggerFactory.getLogger(MediaProcessingWorker.class);
    private static final int DOWNLOAD_BUFFER_SIZE = 8192;

    private final MediaProcessingStateService stateService;
    private final MinioStorageService minioStorageService;
    private final ImageValidationService imageValidationService;
    private final ClamAvScanService clamAvScanService;
    private final ThumbnailGenerationService thumbnailGenerationService;

    public MediaProcessingWorker(
            MediaProcessingStateService stateService,
            MinioStorageService minioStorageService,
            ImageValidationService imageValidationService,
            ClamAvScanService clamAvScanService,
            ThumbnailGenerationService thumbnailGenerationService
    ) {
        this.stateService = stateService;
        this.minioStorageService = minioStorageService;
        this.imageValidationService = imageValidationService;
        this.clamAvScanService = clamAvScanService;
        this.thumbnailGenerationService = thumbnailGenerationService;
    }

    /**
     * Claims and processes one batch of pending {@code MEDIA_UPLOAD_COMPLETED} outbox events.
     *
     * @return number of claimed tasks processed in this batch
     */
    public int processPendingBatch() {
        List<ClaimedProcessingTask> claimedTasks = stateService.claimPendingBatch();
        for (ClaimedProcessingTask task : claimedTasks) {
            processClaimedTask(task);
        }
        return claimedTasks.size();
    }

    /**
     * Processes a single already-claimed asset outside any database transaction.
     * Cleans up any partially uploaded thumbnails on failure while preserving the original object.
     */
    void processClaimedTask(ClaimedProcessingTask task) {
        List<String> uploadedThumbnailKeys = new ArrayList<>();
        try (CorrelationIdSupport.Scope ignored = CorrelationIdSupport.openMdcScope(task.correlationId())) {
            byte[] originalBytes = downloadBoundedOriginalBytes(task);

            ValidatedImageMetadata validatedMetadata = imageValidationService.validate(
                    task.originalFilename(),
                    task.contentType(),
                    task.sizeBytes(),
                    new ByteArrayInputStream(originalBytes)
            );

            ClamAvScanResult scanResult = clamAvScanService.scan(new ByteArrayInputStream(originalBytes));
            if (scanResult.isInfected()) {
                log.warn("Rejected media {} due to malware detection", task.mediaAssetId());
                if (stateService.markRejected(
                        task,
                        true,
                        scanResult.signature(),
                        "Malware detected during security scan"
                ) == CompletionCommitOutcome.COMMITTED) {
                    deleteRejectedOriginalSafely(task);
                }
                return;
            }
            if (scanResult.isError()) {
                log.warn("Malware scan failed for media {}; scheduling retry/failure handling", task.mediaAssetId());
                if (stateService.markRetryableOrRejected(
                        task,
                        true,
                        "Malware scan failed: " + scanResult.errorMessage()
                ) == RetryDecision.RETRIES_EXHAUSTED_REJECTED) {
                    deleteRejectedOriginalSafely(task);
                }
                return;
            }

            List<GeneratedThumbnail> generatedThumbnails = thumbnailGenerationService.generateThumbnails(
                    originalBytes,
                    validatedMetadata.format()
            );

            List<UploadedThumbnailRecord> uploadedRecords = uploadThumbnails(
                    task,
                    generatedThumbnails,
                    uploadedThumbnailKeys
            );

            String sha256Hex = task.existingChecksumSha256() != null
                    ? task.existingChecksumSha256()
                    : computeSha256Hex(originalBytes);

            CompletionCommitOutcome outcome = stateService.markReady(
                    task,
                    validatedMetadata,
                    sha256Hex,
                    uploadedRecords
            );
            if (outcome == CompletionCommitOutcome.STALE_OR_ALREADY_HANDLED) {
                deleteThumbnailsSafely(uploadedThumbnailKeys);
                return;
            }

            log.info("Processed media {} to READY ({}x{}, {} thumbnails)",
                    task.mediaAssetId(), validatedMetadata.width(), validatedMetadata.height(), uploadedRecords.size());
        } catch (InvalidImageException ex) {
            deleteThumbnailsSafely(uploadedThumbnailKeys);
            String reason = "Image validation failed (" + ex.getErrorCode() + ")";
            log.warn("Rejected media {}: {}", task.mediaAssetId(), reason);
            if (stateService.markRejected(task, false, null, reason) == CompletionCommitOutcome.COMMITTED) {
                deleteRejectedOriginalSafely(task);
            }
        } catch (ThumbnailGenerationException ex) {
            deleteThumbnailsSafely(uploadedThumbnailKeys);
            String reason = "Thumbnail generation failed";
            log.warn("Processing error for media {}: {}", task.mediaAssetId(), reason);
            if (stateService.markRetryableOrRejected(task, false, reason) == RetryDecision.RETRIES_EXHAUSTED_REJECTED) {
                deleteRejectedOriginalSafely(task);
            }
        } catch (StorageException | IOException ex) {
            deleteThumbnailsSafely(uploadedThumbnailKeys);
            String reason = "Storage processing error (" + ex.getClass().getSimpleName() + ")";
            log.warn("Transient processing failure for media {}: {}", task.mediaAssetId(), reason);
            if (stateService.markRetryableOrRejected(task, false, reason) == RetryDecision.RETRIES_EXHAUSTED_REJECTED) {
                deleteRejectedOriginalSafely(task);
            }
        } catch (RuntimeException ex) {
            deleteThumbnailsSafely(uploadedThumbnailKeys);
            String reason = "Unexpected processing failure (" + ex.getClass().getSimpleName() + ")";
            log.error("Unexpected failure while processing media {}: {}",
                    task.mediaAssetId(), ex.getClass().getSimpleName());
            if (stateService.markRetryableOrRejected(task, false, reason) == RetryDecision.RETRIES_EXHAUSTED_REJECTED) {
                deleteRejectedOriginalSafely(task);
            }
        }
    }

    private byte[] downloadBoundedOriginalBytes(ClaimedProcessingTask task) throws IOException {
        long maxAllowed = ImageValidationService.MAX_FILE_SIZE_BYTES;
        if (task.sizeBytes() <= 0 || task.sizeBytes() > maxAllowed) {
            throw new InvalidImageException(
                    task.sizeBytes() <= 0
                            ? InvalidImageException.ErrorCode.EMPTY_FILE
                            : InvalidImageException.ErrorCode.FILE_TOO_LARGE,
                    "Stored media size is outside valid bounds"
            );
        }

        try (InputStream in = minioStorageService.downloadObject(task.objectKey())) {
            if (in == null) {
                throw new StorageException("Downloaded object stream was null");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(task.sizeBytes(), maxAllowed));
            byte[] buffer = new byte[DOWNLOAD_BUFFER_SIZE];
            long totalRead = 0;
            int consecutiveZeroReads = 0;
            while (true) {
                int read = in.read(buffer);
                if (read == -1) {
                    break;
                }
                if (read == 0) {
                    consecutiveZeroReads++;
                    if (consecutiveZeroReads > ImageValidationService.MAX_CONSECUTIVE_ZERO_READS) {
                        throw new IOException("Storage download stream stalled with repeated zero-byte reads");
                    }
                    Thread.onSpinWait();
                    continue;
                }
                consecutiveZeroReads = 0;
                totalRead += read;
                if (totalRead > maxAllowed) {
                    throw new InvalidImageException(
                            InvalidImageException.ErrorCode.FILE_TOO_LARGE,
                            "Stored media exceeds maximum allowed 10 MB limit"
                    );
                }
                out.write(buffer, 0, read);
            }
            byte[] bytes = out.toByteArray();
            if (bytes.length == 0) {
                throw new InvalidImageException(
                        InvalidImageException.ErrorCode.EMPTY_FILE,
                        "Stored media object is empty"
                );
            }
            if (bytes.length != task.sizeBytes()) {
                throw new InvalidImageException(
                        InvalidImageException.ErrorCode.SIZE_MISMATCH,
                        "Stored object byte length does not match expected size"
                );
            }
            return bytes;
        }
    }

    private List<UploadedThumbnailRecord> uploadThumbnails(
            ClaimedProcessingTask task,
            List<GeneratedThumbnail> generatedThumbnails,
            List<String> uploadedThumbnailKeys
    ) {
        String bucket = minioStorageService.getBucketName();
        String keyPrefix = "groups/" + task.groupId() + "/thumbnails/" + task.mediaAssetId();
        List<UploadedThumbnailRecord> uploadedRecords = new ArrayList<>(generatedThumbnails.size());

        for (GeneratedThumbnail generated : generatedThumbnails) {
            String thumbnailKey = minioStorageService.generateOpaqueObjectKey(keyPrefix);
            minioStorageService.uploadObject(
                    thumbnailKey,
                    new ByteArrayInputStream(generated.bytes()),
                    generated.bytes().length,
                    generated.contentType()
            );
            uploadedThumbnailKeys.add(thumbnailKey);
            uploadedRecords.add(new UploadedThumbnailRecord(
                    generated.variant(),
                    thumbnailKey,
                    bucket,
                    generated.contentType(),
                    generated.width(),
                    generated.height(),
                    generated.bytes().length
            ));
        }

        return uploadedRecords;
    }

    private void deleteThumbnailsSafely(List<String> thumbnailKeys) {
        for (String key : thumbnailKeys) {
            try {
                minioStorageService.deleteObject(key);
            } catch (RuntimeException ex) {
                log.warn("Best-effort thumbnail cleanup failed ({})", ex.getClass().getSimpleName());
            }
        }
    }

    private void deleteRejectedOriginalSafely(ClaimedProcessingTask task) {
        try {
            minioStorageService.deleteObject(task.objectKey());
            log.info("Removed rejected original object for media {}", task.mediaAssetId());
        } catch (RuntimeException ex) {
            String errorType = ex.getClass().getSimpleName();
            log.warn("Best-effort MinIO cleanup failed for rejected media {} (error={}); "
                            + "DB rejection and quota release remain committed",
                    task.mediaAssetId(), errorType);
            try {
                stateService.recordRejectedObjectCleanupFailure(task.mediaAssetId(), errorType);
            } catch (RuntimeException auditEx) {
                log.warn("Failed recording rejected object cleanup failure marker for media {} ({})",
                        task.mediaAssetId(), auditEx.getClass().getSimpleName());
            }
        }
    }

    private String computeSha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 MessageDigest unavailable", ex);
        }
    }
}
