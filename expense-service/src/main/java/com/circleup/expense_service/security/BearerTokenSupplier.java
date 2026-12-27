package com.circleup.expense_service.security;

import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Supplies the verified caller Bearer JWT from Spring Security's {@link SecurityContextHolder}
 * for outbound service-to-service authorization calls without trusting arbitrary headers or inputs.
 */
@Component
public class BearerTokenSupplier {

    /**
     * Returns the raw verified Bearer JWT value for {@code expectedActorUserId}.
     * Fails closed with {@link InsufficientAuthenticationException} if no verified
     * {@link JwtAuthenticationToken} is present, if the token value is blank, or if the
     * JWT subject does not match {@code expectedActorUserId}.
     */
    public String getVerifiedBearerToken(String expectedActorUserId) {
        if (expectedActorUserId == null || expectedActorUserId.isBlank()) {
            throw new IllegalArgumentException("Actor user ID is required");
        }
        String normalizedExpectedActor = expectedActorUserId.trim();

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuth) || !jwtAuth.isAuthenticated()) {
            throw new InsufficientAuthenticationException(
                    "Verified JWT bearer authentication is required to verify group permission"
            );
        }

        Jwt jwt = jwtAuth.getToken();
        if (jwt == null) {
            throw new InsufficientAuthenticationException(
                    "Verified JWT credentials are missing from security context"
            );
        }

        String tokenSubject = jwt.getSubject();
        if (tokenSubject == null || tokenSubject.isBlank()) {
            throw new InsufficientAuthenticationException("Authenticated JWT subject is missing");
        }

        if (!normalizedExpectedActor.equals(tokenSubject.trim())
                || !normalizedExpectedActor.equals(jwtAuth.getName())) {
            throw new InsufficientAuthenticationException(
                    "Authenticated JWT subject does not match requested actor identity"
            );
        }

        String tokenValue = jwt.getTokenValue();
        if (tokenValue == null || tokenValue.isBlank()) {
            throw new InsufficientAuthenticationException("Authenticated JWT bearer token value is blank");
        }

        return tokenValue;
    }
}
