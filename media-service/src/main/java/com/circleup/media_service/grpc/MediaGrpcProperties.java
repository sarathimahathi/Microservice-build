package com.circleup.media_service.grpc;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for Media Service's internal moderation gRPC server.
 */
@ConfigurationProperties(prefix = "media.grpc.server")
public class MediaGrpcProperties {

    private boolean enabled = false;
    private int port = 9095;
    private String internalServiceSecret = "";
    private String expectedCallerService = "admin-service";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public String getInternalServiceSecret() {
        return internalServiceSecret;
    }

    public void setInternalServiceSecret(String internalServiceSecret) {
        this.internalServiceSecret = internalServiceSecret != null ? internalServiceSecret : "";
    }

    public String getExpectedCallerService() {
        return expectedCallerService;
    }

    public void setExpectedCallerService(String expectedCallerService) {
        this.expectedCallerService = expectedCallerService != null ? expectedCallerService : "";
    }
}
