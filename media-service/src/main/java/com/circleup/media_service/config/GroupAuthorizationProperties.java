package com.circleup.media_service.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Bounded timeout and base-URL configuration properties for the external Group Service
 * authorization boundary. Integration remains disabled (fail-closed via
 * {@link com.circleup.media_service.security.UnconfiguredGroupAuthorizationClient}) until
 * the external Group Service endpoint, auth mechanism, and response schema are confirmed.
 */
@Validated
@ConfigurationProperties(prefix = "media.security.group-service")
public class GroupAuthorizationProperties {

    private boolean enabled = false;

    /**
     * Explicit safety latch preventing accidental activation before an external Group Service
     * endpoint, auth mechanism, and response schema contract is verified.
     */
    private boolean contractVerified = false;

    private String baseUrl = "";

    @Min(value = 100, message = "media.security.group-service.connect-timeout-ms must be at least 100 ms")
    @Max(value = 30000, message = "media.security.group-service.connect-timeout-ms must not exceed 30000 ms")
    private int connectTimeoutMs = 2000;

    @Min(value = 100, message = "media.security.group-service.read-timeout-ms must be at least 100 ms")
    @Max(value = 30000, message = "media.security.group-service.read-timeout-ms must not exceed 30000 ms")
    private int readTimeoutMs = 3000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isContractVerified() {
        return contractVerified;
    }

    public void setContractVerified(boolean contractVerified) {
        this.contractVerified = contractVerified;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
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
}
