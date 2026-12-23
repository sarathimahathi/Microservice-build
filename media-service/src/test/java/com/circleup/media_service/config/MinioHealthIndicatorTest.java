package com.circleup.media_service.config;

import io.minio.BucketExistsArgs;
import io.minio.MinioClient;
import io.minio.errors.MinioException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MinioHealthIndicatorTest {

    @Mock
    private MinioClient minioClient;

    private MinioProperties minioProperties;
    private MinioHealthIndicator healthIndicator;

    @BeforeEach
    void setUp() {
        minioProperties = new MinioProperties();
        minioProperties.setEndpoint("http://localhost:9000");
        minioProperties.setAccessKey("test-access-key");
        minioProperties.setSecretKey("test-secret-key");
        minioProperties.setBucket("circleup-media");
        healthIndicator = new MinioHealthIndicator(minioClient, minioProperties);
    }

    @Test
    void reportsUpWhenMinioReachableAndBucketExists() throws Exception {
        when(minioClient.bucketExists(any(BucketExistsArgs.class))).thenReturn(true);

        Health health = healthIndicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails())
                .containsEntry("bucket", "circleup-media")
                .containsEntry("bucketExists", true)
                .doesNotContainKeys("accessKey", "secretKey", "endpoint");
    }

    @Test
    void reportsDownWhenBucketMissing() throws Exception {
        when(minioClient.bucketExists(any(BucketExistsArgs.class))).thenReturn(false);

        Health health = healthIndicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails())
                .containsEntry("bucket", "circleup-media")
                .containsEntry("bucketExists", false)
                .doesNotContainKeys("accessKey", "secretKey", "endpoint");
    }

    @Test
    void reportsDownWithoutExposingSecretsWhenUnreachable() throws Exception {
        when(minioClient.bucketExists(any(BucketExistsArgs.class)))
                .thenThrow(new MinioException("connection failed"));

        Health health = healthIndicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails())
                .containsEntry("bucket", "circleup-media")
                .containsKey("reason")
                .doesNotContainKeys("accessKey", "secretKey", "endpoint");
    }
}
