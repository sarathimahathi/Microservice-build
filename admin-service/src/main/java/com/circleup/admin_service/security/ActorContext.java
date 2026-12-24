package com.circleup.admin_service.security;

import java.util.Set;

/**
 * Immutable representation of the authenticated caller resolved strictly from
 * a verified JWT security context.
 */
public record ActorContext(String userId, Set<String> authorities) {

    public ActorContext {
        authorities = authorities == null ? Set.of() : Set.copyOf(authorities);
    }

    public boolean hasRole(String role) {
        if (role == null || role.isBlank()) {
            return false;
        }
        String normalized = role.startsWith("ROLE_") ? role : "ROLE_" + role;
        return authorities.contains(normalized);
    }
}
