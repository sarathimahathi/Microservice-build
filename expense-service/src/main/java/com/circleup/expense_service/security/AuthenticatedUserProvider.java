package com.circleup.expense_service.security;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class AuthenticatedUserProvider {

    private static final int MAX_USER_ID_LENGTH = 100;

    /**
     * Resolves the authenticated principal ID from Spring SecurityContext.
     * Fails closed when no authenticated non-anonymous principal is present.
     */
    public String getCurrentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw new InsufficientAuthenticationException("Authentication is required");
        }

        String name = authentication.getName();
        if (name == null || name.isBlank() || "anonymousUser".equals(name)) {
            throw new InsufficientAuthenticationException("Authenticated principal is missing");
        }

        String normalized = name.trim();
        if (normalized.length() > MAX_USER_ID_LENGTH) {
            throw new IllegalArgumentException(
                    "Authenticated user ID must not exceed " + MAX_USER_ID_LENGTH + " characters"
            );
        }

        return normalized;
    }
}
