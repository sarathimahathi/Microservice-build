package com.circleup.media_service.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties governing upload intent sessions and short-lived upload expirations.
 */
@Validated
@ConfigurationProperties(prefix = "media.upload")
public class UploadProperties {

    @Min(value = 30, message = "media.upload.session-expiry-seconds must be at least 30 seconds")
    @Max(value = 3600, message = "media.upload.session-expiry-seconds must not exceed 3600 seconds")
    private int sessionExpirySeconds = 300;

    public int getSessionExpirySeconds() {
        return sessionExpirySeconds;
    }

    public void setSessionExpirySeconds(int sessionExpirySeconds) {
        this.sessionExpirySeconds = sessionExpirySeconds;
    }
}
