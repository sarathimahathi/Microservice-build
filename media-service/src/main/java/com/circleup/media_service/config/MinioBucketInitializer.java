package com.circleup.media_service.config;

import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.errors.MinioException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Ensures the configured private MinIO bucket exists on startup.
 * MinIO buckets are created private by default; no public policy is applied.
 */
@Component
public class MinioBucketInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(MinioBucketInitializer.class);

    private final MinioClient minioClient;
    private final MinioProperties minioProperties;

    public MinioBucketInitializer(MinioClient minioClient, MinioProperties minioProperties) {
        this.minioClient = minioClient;
        this.minioProperties = minioProperties;
    }

    @Override
    public void run(ApplicationArguments args) {
        ensureBucketExists();
    }

    /**
     * Checks whether the configured bucket exists and creates it privately if absent.
     */
    public void ensureBucketExists() {
        String bucket = minioProperties.getBucket();
        try {
            boolean exists = minioClient.bucketExists(
                    BucketExistsArgs.builder()
                            .bucket(bucket)
                            .build()
            );

            if (exists) {
                log.info("MinIO private bucket '{}' already exists", bucket);
                return;
            }

            minioClient.makeBucket(
                    MakeBucketArgs.builder()
                            .bucket(bucket)
                            .build()
            );
            log.info("Created private MinIO bucket '{}'", bucket);
        } catch (MinioException ex) {
            log.error("Failed to initialize MinIO bucket '{}': {}", bucket, ex.getClass().getSimpleName());
            throw new IllegalStateException("Failed to initialize MinIO bucket '" + bucket + "'", ex);
        } catch (RuntimeException ex) {
            log.error("Unexpected error initializing MinIO bucket '{}': {}", bucket, ex.getClass().getSimpleName());
            throw new IllegalStateException("Failed to initialize MinIO bucket '" + bucket + "'", ex);
        }
    }
}
