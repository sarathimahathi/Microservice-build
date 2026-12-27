package com.circleup.media_service.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for connecting to the ClamAV daemon ({@code clamd}) over TCP.
 */
@Validated
@ConfigurationProperties(prefix = "clamav")
public class ClamAvProperties {

    @NotBlank(message = "clamav.host must be configured")
    private String host = "localhost";

    @Min(value = 1, message = "clamav.port must be between 1 and 65535")
    @Max(value = 65535, message = "clamav.port must be between 1 and 65535")
    private int port = 3310;

    @Min(value = 100, message = "clamav.connect-timeout-ms must be at least 100 ms")
    @Max(value = 60000, message = "clamav.connect-timeout-ms must not exceed 60000 ms")
    private int connectTimeoutMs = 3000;

    @Min(value = 1000, message = "clamav.read-timeout-ms must be at least 1000 ms")
    @Max(value = 120000, message = "clamav.read-timeout-ms must not exceed 120000 ms")
    private int readTimeoutMs = 30000;

    @Min(value = 1024, message = "clamav.chunk-size-bytes must be at least 1024 bytes")
    @Max(value = 1048576, message = "clamav.chunk-size-bytes must not exceed 1048576 bytes")
    private int chunkSizeBytes = 32768;

    @Min(value = 1, message = "clamav.max-concurrent-scans must be at least 1")
    @Max(value = 16, message = "clamav.max-concurrent-scans must not exceed 16")
    private int maxConcurrentScans = 2;

    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = host;
    }

    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    public int getChunkSizeBytes() {
        return chunkSizeBytes;
    }

    public void setChunkSizeBytes(int chunkSizeBytes) {
        this.chunkSizeBytes = chunkSizeBytes;
    }

    public int getMaxConcurrentScans() {
        return maxConcurrentScans;
    }

    public void setMaxConcurrentScans(int maxConcurrentScans) {
        this.maxConcurrentScans = maxConcurrentScans;
    }
}
