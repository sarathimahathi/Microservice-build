package com.circleup.media_service.service;

import com.circleup.media_service.config.MinioProperties;
import com.circleup.media_service.exception.StorageException;
import io.minio.GetObjectArgs;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.Http;
import io.minio.MinioClient;
import io.minio.PostPolicy;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.errors.MinioException;
import java.io.InputStream;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Reusable service for private object storage operations in MinIO.
 * Keeps all storage interactions decoupled from controllers and database entities.
 */
@Service
public class MinioStorageService {

    public static final int MAX_OBJECT_KEY_LENGTH = 512;
    public static final int MAX_PRESIGNED_EXPIRY_SECONDS = 3600;

    private static final Logger log = LoggerFactory.getLogger(MinioStorageService.class);
    private static final Pattern SAFE_PREFIX_PATTERN = Pattern.compile("^[a-zA-Z0-9/_-]+$");
    private static final Pattern SAFE_OBJECT_KEY_PATTERN = Pattern.compile("^[a-zA-Z0-9/._-]+$");

    private final MinioClient minioClient;
    private final MinioProperties minioProperties;

    public MinioStorageService(MinioClient minioClient, MinioProperties minioProperties) {
        this.minioClient = minioClient;
        this.minioProperties = minioProperties;
    }

    /**
     * Generates an opaque, collision-free object key under the given logical prefix.
     * Never uses original filenames so stored keys remain non-guessable and safe.
     */
    public String generateOpaqueObjectKey(String prefix) {
        String normalizedPrefix = validateAndNormalizePrefix(prefix);
        return normalizedPrefix + "/" + UUID.randomUUID();
    }

    /**
     * Uploads an object stream into the configured private MinIO bucket using an opaque key.
     */
    public void uploadObject(String objectKey, InputStream inputStream, long sizeBytes, String contentType) {
        validateObjectKey(objectKey);
        if (inputStream == null) {
            throw new IllegalArgumentException("Upload inputStream must not be null");
        }
        if (sizeBytes <= 0) {
            throw new IllegalArgumentException("Upload sizeBytes must be greater than zero");
        }
        if (contentType == null || contentType.isBlank()) {
            throw new IllegalArgumentException("Upload contentType must not be blank");
        }

        String bucket = minioProperties.getBucket();
        try {
            minioClient.putObject(
                    PutObjectArgs.builder()
                            .bucket(bucket)
                            .object(objectKey)
                            .stream(inputStream, sizeBytes, -1L)
                            .contentType(contentType)
                            .build()
            );
            log.info("Uploaded object '{}' ({} bytes, {}) to bucket '{}'", objectKey, sizeBytes, contentType, bucket);
        } catch (MinioException ex) {
            log.error("MinIO upload failed for key '{}' in bucket '{}': {}",
                    objectKey, bucket, ex.getClass().getSimpleName());
            throw new StorageException("Failed to upload object '" + objectKey + "'", ex);
        } catch (RuntimeException ex) {
            log.error("Unexpected upload error for key '{}' in bucket '{}': {}",
                    objectKey, bucket, ex.getClass().getSimpleName());
            throw new StorageException("Failed to upload object '" + objectKey + "'", ex);
        }
    }

    /**
     * Retrieves an object stream from the configured private MinIO bucket.
     * Callers are responsible for closing the returned {@link InputStream}.
     */
    public InputStream downloadObject(String objectKey) {
        validateObjectKey(objectKey);
        String bucket = minioProperties.getBucket();
        try {
            InputStream stream = minioClient.getObject(
                    GetObjectArgs.builder()
                            .bucket(bucket)
                            .object(objectKey)
                            .build()
            );
            log.debug("Opened download stream for object '{}' in bucket '{}'", objectKey, bucket);
            return stream;
        } catch (MinioException ex) {
            log.error("MinIO download failed for key '{}' in bucket '{}': {}",
                    objectKey, bucket, ex.getClass().getSimpleName());
            throw new StorageException("Failed to download object '" + objectKey + "'", ex);
        } catch (RuntimeException ex) {
            log.error("Unexpected download error for key '{}' in bucket '{}': {}",
                    objectKey, bucket, ex.getClass().getSimpleName());
            throw new StorageException("Failed to download object '" + objectKey + "'", ex);
        }
    }

    /**
     * Deletes an object from the configured private MinIO bucket.
     */
    public void deleteObject(String objectKey) {
        validateObjectKey(objectKey);
        String bucket = minioProperties.getBucket();
        try {
            minioClient.removeObject(
                    RemoveObjectArgs.builder()
                            .bucket(bucket)
                            .object(objectKey)
                            .build()
            );
            log.info("Deleted object '{}' from bucket '{}'", objectKey, bucket);
        } catch (MinioException ex) {
            log.error("MinIO delete failed for key '{}' in bucket '{}': {}",
                    objectKey, bucket, ex.getClass().getSimpleName());
            throw new StorageException("Failed to delete object '" + objectKey + "'", ex);
        } catch (RuntimeException ex) {
            log.error("Unexpected delete error for key '{}' in bucket '{}': {}",
                    objectKey, bucket, ex.getClass().getSimpleName());
            throw new StorageException("Failed to delete object '" + objectKey + "'", ex);
        }
    }

    /**
     * Checks whether an object exists in the configured private MinIO bucket.
     */
    public boolean objectExists(String objectKey) {
        validateObjectKey(objectKey);
        String bucket = minioProperties.getBucket();
        try {
            minioClient.statObject(
                    StatObjectArgs.builder()
                            .bucket(bucket)
                            .object(objectKey)
                            .build()
            );
            return true;
        } catch (ErrorResponseException ex) {
            if (isNotFoundError(ex)) {
                return false;
            }
            log.error("MinIO stat failed for key '{}' in bucket '{}': {}",
                    objectKey, bucket, ex.getClass().getSimpleName());
            throw new StorageException("Failed to check existence of object '" + objectKey + "'", ex);
        } catch (MinioException ex) {
            log.error("MinIO stat failed for key '{}' in bucket '{}': {}",
                    objectKey, bucket, ex.getClass().getSimpleName());
            throw new StorageException("Failed to check existence of object '" + objectKey + "'", ex);
        } catch (RuntimeException ex) {
            log.error("Unexpected stat error for key '{}' in bucket '{}': {}",
                    objectKey, bucket, ex.getClass().getSimpleName());
            throw new StorageException("Failed to check existence of object '" + objectKey + "'", ex);
        }
    }

    /**
     * Returns the configured private bucket name without exposing connection credentials.
     */
    public String getBucketName() {
        return minioProperties.getBucket();
    }

    /**
     * Generates a short-lived presigned GET URL using the configured default expiry.
     */
    public String generatePresignedGetUrl(String objectKey) {
        return generatePresignedGetUrl(objectKey, Duration.ofSeconds(minioProperties.getPresignedUrlExpirySeconds()));
    }

    /**
     * Generates a short-lived presigned GET URL bounded between 1 second and 1 hour.
     */
    public String generatePresignedGetUrl(String objectKey, Duration expiry) {
        validateObjectKey(objectKey);
        long expirySeconds = validateExpirySeconds(expiry);

        String bucket = minioProperties.getBucket();
        try {
            String url = minioClient.getPresignedObjectUrl(
                    GetPresignedObjectUrlArgs.builder()
                            .method(Http.Method.GET)
                            .bucket(bucket)
                            .object(objectKey)
                            .expiry((int) expirySeconds, TimeUnit.SECONDS)
                            .build()
            );
            log.debug("Generated presigned GET URL in bucket '{}' (expires in {}s)", bucket, expirySeconds);
            return url;
        } catch (MinioException ex) {
            log.error("MinIO presigned GET URL generation failed in bucket '{}': {}",
                    bucket, ex.getClass().getSimpleName());
            throw new StorageException("Failed to generate presigned GET URL", ex);
        } catch (RuntimeException ex) {
            log.error("Unexpected presigned GET URL error in bucket '{}': {}",
                    bucket, ex.getClass().getSimpleName());
            throw new StorageException("Failed to generate presigned GET URL", ex);
        }
    }

    /**
     * Generates a short-lived S3/MinIO presigned POST policy enforcing exact bucket, exact object key,
     * exact {@code Content-Type}, and {@code content-length-range}.
     */
    public PresignedPostUpload generatePresignedPostUpload(
            String objectKey,
            String contentType,
            long minSizeBytes,
            long maxSizeBytes,
            Duration expiry
    ) {
        validateObjectKey(objectKey);
        if (contentType == null || contentType.isBlank()) {
            throw new IllegalArgumentException("Upload contentType must not be blank");
        }
        if (minSizeBytes < 1 || maxSizeBytes < minSizeBytes) {
            throw new IllegalArgumentException("Content length range must be positive and well-ordered");
        }
        long expirySeconds = validateExpirySeconds(expiry);

        String bucket = minioProperties.getBucket();
        try {
            ZonedDateTime expirationTime = ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(expirySeconds);
            PostPolicy policy = new PostPolicy(bucket, expirationTime);
            policy.addEqualsCondition("key", objectKey);
            policy.addEqualsCondition("Content-Type", contentType);
            policy.addContentLengthRangeCondition(minSizeBytes, maxSizeBytes);

            Map<String, String> signedFields = minioClient.getPresignedPostFormData(policy);
            Map<String, String> formFields = new LinkedHashMap<>();
            formFields.put("key", objectKey);
            formFields.put("Content-Type", contentType);
            formFields.putAll(signedFields);

            String baseEndpoint = minioProperties.getEndpoint().replaceAll("/+$", "");
            String uploadUrl = baseEndpoint + "/" + bucket;

            log.debug("Generated presigned POST policy in bucket '{}' (expires in {}s)", bucket, expirySeconds);
            return new PresignedPostUpload(uploadUrl, Collections.unmodifiableMap(formFields));
        } catch (MinioException ex) {
            log.error("MinIO presigned POST policy generation failed in bucket '{}': {}",
                    bucket, ex.getClass().getSimpleName());
            throw new StorageException("Failed to generate presigned POST policy", ex);
        } catch (RuntimeException ex) {
            log.error("Unexpected presigned POST policy error in bucket '{}': {}",
                    bucket, ex.getClass().getSimpleName());
            throw new StorageException("Failed to generate presigned POST policy", ex);
        }
    }

    private long validateExpirySeconds(Duration expiry) {
        if (expiry == null || expiry.isZero() || expiry.isNegative()) {
            throw new IllegalArgumentException("Presigned URL expiry must be positive");
        }
        long expirySeconds = expiry.toSeconds();
        if (expirySeconds < 1 || expirySeconds > MAX_PRESIGNED_EXPIRY_SECONDS) {
            throw new IllegalArgumentException(
                    "Presigned URL expiry must be between 1 and " + MAX_PRESIGNED_EXPIRY_SECONDS + " seconds");
        }
        return expirySeconds;
    }

    /**
     * Multipart form target and signed policy fields required for direct-to-MinIO POST upload.
     */
    public record PresignedPostUpload(
            String uploadUrl,
            Map<String, String> formFields
    ) {
    }

    private void validateObjectKey(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new IllegalArgumentException("Object key must not be null or blank");
        }
        if (objectKey.length() > MAX_OBJECT_KEY_LENGTH) {
            throw new IllegalArgumentException("Object key exceeds max length of " + MAX_OBJECT_KEY_LENGTH);
        }
        if (objectKey.startsWith("/") || objectKey.endsWith("/") || objectKey.contains("//")) {
            throw new IllegalArgumentException("Object key must be a normalized relative key without leading/trailing slashes");
        }
        if (objectKey.contains("..") || !SAFE_OBJECT_KEY_PATTERN.matcher(objectKey).matches()) {
            throw new IllegalArgumentException("Object key contains invalid or unsafe characters");
        }
    }

    private String validateAndNormalizePrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            throw new IllegalArgumentException("Object key prefix must not be null or blank");
        }
        String trimmed = prefix.replaceAll("^/+|/+$", "");
        if (trimmed.isEmpty() || trimmed.contains("..") || trimmed.contains("//")
                || !SAFE_PREFIX_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("Object key prefix contains invalid or unsafe characters");
        }
        return trimmed;
    }

    private boolean isNotFoundError(ErrorResponseException ex) {
        if (ex.errorResponse() != null && ex.errorResponse().code() != null) {
            String code = ex.errorResponse().code();
            if ("NoSuchKey".equals(code) || "NoSuchObject".equals(code)) {
                return true;
            }
        }
        return ex.response() != null && ex.response().code() == 404;
    }
}
