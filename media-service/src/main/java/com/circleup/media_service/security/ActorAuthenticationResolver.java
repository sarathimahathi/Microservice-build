package com.circleup.media_service.security;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Integration boundary for resolving the verified authenticated actor identity from an incoming request.
 * Implementations must never trust user IDs supplied in request bodies or unverified client headers.
 */
public interface ActorAuthenticationResolver {

    /**
     * Resolves the authenticated actor user ID for the current request, or throws
     * {@link com.circleup.media_service.exception.AuthenticationRequiredException} if absent or invalid.
     */
    String resolveAuthenticatedUserId(HttpServletRequest request);
}
