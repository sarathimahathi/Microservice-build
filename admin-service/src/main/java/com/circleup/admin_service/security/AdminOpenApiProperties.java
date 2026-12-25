package com.circleup.admin_service.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Controls whether Swagger UI and OpenAPI schema endpoints are publicly
 * readable (explicit local development choice) or restricted to admin/moderator roles.
 */
@ConfigurationProperties(prefix = "circleup.security.openapi")
public class AdminOpenApiProperties {

    private boolean publicAccess = false;

    public boolean isPublicAccess() {
        return publicAccess;
    }

    public void setPublicAccess(boolean publicAccess) {
        this.publicAccess = publicAccess;
    }
}
