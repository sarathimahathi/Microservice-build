package com.circleup.media_service.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for connecting to MinIO private object storage.
 * Values are bound from {@code minio.*} in {@code application.properties} and environment variables.
 */
@Validated
@ConfigurationProperties(prefix = "minio")
public class MinioProperties {

    @NotBlank(message = "minio.endpoint must be configured")
    private String endpoint;

    /**
     * Optional externally reachable MinIO URL (for example http://localhost:9000 when running in Docker
     * with internal minio.endpoint=http://minio:9000) used directly for SigV4 presigned URL signing.
     */
    private String publicEndpoint = "";

    private String region = "us-east-1";

    @NotBlank(message = "minio.access-key must be configured")
    private String accessKey;

    @NotBlank(message = "minio.secret-key must be configured")
    private String secretKey;

    @NotBlank(message = "minio.bucket must be configured")
    private String bucket;

    @Min(value = 1, message = "minio.presigned-url-expiry-seconds must be at least 1")
    @Max(value = 3600, message = "minio.presigned-url-expiry-seconds must not exceed 3600")
    private int presignedUrlExpirySeconds = 300;

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getAccessKey() {
        return accessKey;
    }

    public void setAccessKey(String accessKey) {
        this.accessKey = accessKey;
    }

    public String getSecretKey() {
        return secretKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }

    public String getBucket() {
        return bucket;
    }

    public void setBucket(String bucket) {
        this.bucket = bucket;
    }

    public int getPresignedUrlExpirySeconds() {
        return presignedUrlExpirySeconds;
    }

    public void setPresignedUrlExpirySeconds(int presignedUrlExpirySeconds) {
        this.presignedUrlExpirySeconds = presignedUrlExpirySeconds;
    }

    public String getPublicEndpoint() {
        return publicEndpoint;
    }

    public void setPublicEndpoint(String publicEndpoint) {
        this.publicEndpoint = publicEndpoint;
    }

    public String getRegion() {
        return region;
    }

    public void setRegion(String region) {
        this.region = region;
    }

    public String resolvePresignEndpoint() {
        return (publicEndpoint != null && !publicEndpoint.isBlank()) ? publicEndpoint.trim() : endpoint;
    }
}
