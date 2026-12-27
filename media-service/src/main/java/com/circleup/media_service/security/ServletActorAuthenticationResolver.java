package com.circleup.media_service.security;

import com.circleup.media_service.exception.AuthenticationRequiredException;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import org.springframework.stereotype.Component;

/**
 * Fail-closed default authentication resolver.
 * Accepts only a container- or security-filter-verified {@link Principal}; rejects anonymous requests
 * and never falls back to request-body actor IDs or untrusted client headers.
 */
@Component
public class ServletActorAuthenticationResolver implements ActorAuthenticationResolver {

    @Override
    public String resolveAuthenticatedUserId(HttpServletRequest request) {
        if (request == null) {
            throw new AuthenticationRequiredException("Authentication is required");
        }
        Principal principal = request.getUserPrincipal();
        if (principal == null || principal.getName() == null || principal.getName().isBlank()) {
            throw new AuthenticationRequiredException(
                    "Authentication is required: no verified security principal is present on this request"
            );
        }
        return principal.getName().trim();
    }
}
