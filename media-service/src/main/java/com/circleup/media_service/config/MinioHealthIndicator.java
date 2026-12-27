package com.circleup.media_service.config;

import io.minio.BucketExistsArgs;
import io.minio.MinioClient;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Spring Boot Actuator health indicator verifying MinIO reachability and bucket presence
 * without exposing credentials or endpoint secrets.
 */
@Component("minio")
public class MinioHealthIndicator implements HealthIndicator {

    private final MinioClient minioClient;
    private final MinioProperties minioProperties;

    public MinioHealthIndicator(MinioClient minioClient, MinioProperties minioProperties) {
        this.minioClient = minioClient;
        this.minioProperties = minioProperties;
    }

    @Override
    public Health health() {
        String bucket = minioProperties.getBucket();
        try {
            boolean bucketExists = minioClient.bucketExists(
                    BucketExistsArgs.builder()
                            .bucket(bucket)
                            .build()
            );

            if (bucketExists) {
                return Health.up()
                        .withDetail("bucket", bucket)
                        .withDetail("bucketExists", true)
                        .build();
            }

            return Health.down()
                    .withDetail("bucket", bucket)
                    .withDetail("bucketExists", false)
                    .withDetail("reason", "Configured MinIO bucket does not exist")
                    .build();
        } catch (Exception ex) {
            return Health.down()
                    .withDetail("bucket", bucket)
                    .withDetail("reason", "MinIO is unreachable (" + ex.getClass().getSimpleName() + ")")
                    .build();
        }
    }
}
