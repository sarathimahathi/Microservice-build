package com.circleup.admin_service.security;

import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Extracts the authenticated actor identity exclusively from the verified JWT
 * in {@link SecurityContextHolder}; never trusts arbitrary request headers.
 */
@Component
public class ActorIdentityResolver {

    private final AdminJwtProperties jwtProperties;

    public ActorIdentityResolver(AdminJwtProperties jwtProperties) {
        this.jwtProperties = jwtProperties;
    }

    public ActorContext requireAuthenticatedActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw new AuthenticationCredentialsNotFoundException("Authenticated principal is required.");
        }

        if (!(authentication.getPrincipal() instanceof Jwt jwt)) {
            throw new InsufficientAuthenticationException("Verified JWT principal is required.");
        }

        String userId = jwt.getClaimAsString(jwtProperties.getUserIdClaim());
        if (!StringUtils.hasText(userId)) {
            throw new InsufficientAuthenticationException("Authenticated token is missing user identifier.");
        }

        Set<String> authorities = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(StringUtils::hasText)
                .collect(Collectors.toUnmodifiableSet());

        return new ActorContext(userId.trim(), authorities);
    }
}
