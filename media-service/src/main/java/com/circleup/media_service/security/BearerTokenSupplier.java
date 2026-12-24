package com.circleup.media_service.security;

import com.circleup.media_service.exception.AuthenticationRequiredException;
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
     * Fails closed with {@link AuthenticationRequiredException} if no verified
     * {@link JwtAuthenticationToken} is present, if the token value is blank, or if the
     * JWT subject does not match {@code expectedActorUserId}.
     */
    public String getVerifiedBearerToken(String expectedActorUserId) {
        String normalizedExpectedActor = ActorIdentityValidator.validateAndNormalize(expectedActorUserId);

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuth) || !jwtAuth.isAuthenticated()) {
            throw new AuthenticationRequiredException(
                    "Verified JWT bearer authentication is required to verify group permission"
            );
        }

        Jwt jwt = jwtAuth.getToken();
        if (jwt == null) {
            throw new AuthenticationRequiredException(
                    "Verified JWT credentials are missing from security context"
            );
        }

        String tokenSubject = jwt.getSubject();
        if (tokenSubject == null || tokenSubject.isBlank()) {
            throw new AuthenticationRequiredException("Authenticated JWT subject is missing");
        }

        String normalizedSubject = ActorIdentityValidator.validateAndNormalize(tokenSubject);
        if (!normalizedExpectedActor.equals(normalizedSubject)
                || !normalizedExpectedActor.equals(jwtAuth.getName())) {
            throw new AuthenticationRequiredException(
                    "Authenticated JWT subject does not match requested actor identity"
            );
        }

        String tokenValue = jwt.getTokenValue();
        if (tokenValue == null || tokenValue.isBlank()) {
            throw new AuthenticationRequiredException("Authenticated JWT bearer token value is blank");
        }

        return tokenValue;
    }
}
