package com.circleup.admin_service.security;

/**
 * Centralized role names and SpEL expressions for Admin Service authorization boundaries.
 */
public final class AdminRoles {

    public static final String ADMIN = "ADMIN";
    public static final String MODERATOR = "MODERATOR";

    public static final String ROLE_ADMIN = "ROLE_ADMIN";
    public static final String ROLE_MODERATOR = "ROLE_MODERATOR";

    public static final String HAS_ADMIN = "hasRole('ADMIN')";
    public static final String HAS_ADMIN_OR_MODERATOR = "hasAnyRole('ADMIN', 'MODERATOR')";

    private AdminRoles() {
    }
}
