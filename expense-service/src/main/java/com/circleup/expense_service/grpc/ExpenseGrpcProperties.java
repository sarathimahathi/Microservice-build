package com.circleup.expense_service.grpc;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "circleup.grpc.server")
public class ExpenseGrpcProperties {

    private boolean enabled = false;
    private int port = 9091;
    private String rolesClaim = "roles";
    private String rolePrefix = "ROLE_";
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

    public String getRolesClaim() {
        return rolesClaim;
    }

    public void setRolesClaim(String rolesClaim) {
        this.rolesClaim = rolesClaim != null ? rolesClaim : "";
    }

    public String getRolePrefix() {
        return rolePrefix;
    }

    public void setRolePrefix(String rolePrefix) {
        this.rolePrefix = rolePrefix != null ? rolePrefix : "";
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
