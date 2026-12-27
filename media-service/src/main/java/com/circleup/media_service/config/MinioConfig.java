package com.circleup.media_service.config;

import io.minio.MinioClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configures the {@link MinioClient} bean for private object storage access.
 */
@Configuration
@EnableConfigurationProperties(MinioProperties.class)
public class MinioConfig {

    @Bean
    public MinioClient minioClient(MinioProperties properties) {
        return MinioClient.builder()
                .endpoint(properties.getEndpoint())
                .credentials(properties.getAccessKey(), properties.getSecretKey())
                .build();
    }

    /**
     * Dedicated presigning client targeting {@code minio.public-endpoint} (when set) with an explicit
     * S3 region so SigV4 presigned URLs are generated natively for external clients without rewriting
     * signed URL hosts or requiring in-container network access to the public endpoint.
     */
    @Bean
    public MinioPresignClient minioPresignClient(MinioClient internalClient, MinioProperties properties) {
        String normalizedInternal = normalizeEndpoint(properties.getEndpoint());
        String normalizedPublic = normalizeEndpoint(properties.resolvePresignEndpoint());
        if (normalizedPublic.equals(normalizedInternal)) {
            return new MinioPresignClient(internalClient, normalizedInternal);
        }
        String effectiveRegion = (properties.getRegion() != null && !properties.getRegion().isBlank())
                ? properties.getRegion().trim()
                : "us-east-1";
        MinioClient externalSigningClient = MinioClient.builder()
                .endpoint(normalizedPublic)
                .region(effectiveRegion)
                .credentials(properties.getAccessKey(), properties.getSecretKey())
                .build();
        return new MinioPresignClient(externalSigningClient, normalizedPublic);
    }

    private static String normalizeEndpoint(String endpoint) {
        return endpoint == null ? "" : endpoint.trim().replaceAll("/+$", "");
    }

    public record MinioPresignClient(MinioClient client, String endpoint) {
    }
}
