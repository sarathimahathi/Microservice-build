package com.circleup.admin_service.grpc;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for Admin Service's synchronous internal gRPC enforcement clients.
 */
@ConfigurationProperties(prefix = "circleup.grpc.enforcement")
public class AdminGrpcClientProperties {

    private boolean enabled = false;
    private String callerServiceName = "admin-service";
    private String internalServiceSecret = "";
    private TargetProperties expense = new TargetProperties("localhost", 9091, 3000L, 3, 150L);
    private TargetProperties media = new TargetProperties("localhost", 9095, 4000L, 3, 150L);

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getCallerServiceName() {
        return callerServiceName;
    }

    public void setCallerServiceName(String callerServiceName) {
        this.callerServiceName = callerServiceName != null ? callerServiceName : "";
    }

    public String getInternalServiceSecret() {
        return internalServiceSecret;
    }

    public void setInternalServiceSecret(String internalServiceSecret) {
        this.internalServiceSecret = internalServiceSecret != null ? internalServiceSecret : "";
    }

    public TargetProperties getExpense() {
        return expense;
    }

    public void setExpense(TargetProperties expense) {
        if (expense != null) {
            this.expense = expense;
        }
    }

    public TargetProperties getMedia() {
        return media;
    }

    public void setMedia(TargetProperties media) {
        if (media != null) {
            this.media = media;
        }
    }

    public static class TargetProperties {

        private String host = "localhost";
        private int port;
        private long deadlineMs = 3000L;
        private int maxAttempts = 3;
        private long retryBackoffMs = 150L;

        public TargetProperties() {
        }

        public TargetProperties(String host, int port, long deadlineMs, int maxAttempts, long retryBackoffMs) {
            this.host = host;
            this.port = port;
            this.deadlineMs = deadlineMs;
            this.maxAttempts = maxAttempts;
            this.retryBackoffMs = retryBackoffMs;
        }

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host != null ? host : "localhost";
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public long getDeadlineMs() {
            return deadlineMs;
        }

        public void setDeadlineMs(long deadlineMs) {
            this.deadlineMs = deadlineMs;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public long getRetryBackoffMs() {
            return retryBackoffMs;
        }

        public void setRetryBackoffMs(long retryBackoffMs) {
            this.retryBackoffMs = retryBackoffMs;
        }
    }
}
