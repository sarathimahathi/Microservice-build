package com.circleup.admin_service.security;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Converts a cryptographically verified {@link Jwt} into a {@link JwtAuthenticationToken}
 * using configurable claim mappings. Fails closed when user identity or expected
 * audience is invalid, and grants zero privileged roles when {@code roles-claim} is unconfigured.
 */
@Component
public class JwtRoleConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private final AdminJwtProperties jwtProperties;

    public JwtRoleConverter(AdminJwtProperties jwtProperties) {
        this.jwtProperties = jwtProperties;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        String userId = jwt.getClaimAsString(jwtProperties.getUserIdClaim());
        if (!StringUtils.hasText(userId)) {
            throw new InvalidBearerTokenException("Token is missing required user identifier claim.");
        }

        validateIssuerIfConfigured(jwt);
        validateAudienceIfConfigured(jwt);

        Set<GrantedAuthority> authorities = extractAuthorities(jwt);
        return new JwtAuthenticationToken(jwt, authorities, userId.trim());
    }

    private void validateIssuerIfConfigured(Jwt jwt) {
        String expectedIssuer = jwtProperties.getExpectedIssuer();
        if (!StringUtils.hasText(expectedIssuer)) {
            return;
        }

        String tokenIssuer = jwt.getClaimAsString(JwtClaimNames.ISS);
        if (!StringUtils.hasText(tokenIssuer) || !expectedIssuer.trim().equals(tokenIssuer.trim())) {
            throw new InvalidBearerTokenException("Token issuer is not accepted by this service.");
        }
    }

    private void validateAudienceIfConfigured(Jwt jwt) {
        List<String> expectedAudience = jwtProperties.getExpectedAudience();
        if (expectedAudience == null || expectedAudience.isEmpty()) {
            return;
        }

        List<String> tokenAudience = jwt.getAudience();
        boolean matches = tokenAudience != null
                && expectedAudience.stream()
                .filter(StringUtils::hasText)
                .anyMatch(tokenAudience::contains);

        if (!matches) {
            throw new InvalidBearerTokenException("Token audience is not accepted by this service.");
        }
    }

    private Set<GrantedAuthority> extractAuthorities(Jwt jwt) {
        String rolesClaim = jwtProperties.getRolesClaim();
        if (!StringUtils.hasText(rolesClaim)) {
            return Set.of();
        }

        Object rawClaim = jwt.getClaim(rolesClaim.trim());
        if (rawClaim == null) {
            return Set.of();
        }

        Set<String> rawRoles = new LinkedHashSet<>();
        if (rawClaim instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item instanceof String roleValue && StringUtils.hasText(roleValue)) {
                    rawRoles.add(roleValue.trim());
                }
            }
        } else if (rawClaim instanceof String delimited) {
            Arrays.stream(delimited.split("[,\\s]+"))
                    .map(String::trim)
                    .filter(StringUtils::hasText)
                    .forEach(rawRoles::add);
        }

        String prefix = jwtProperties.getRolePrefix();
        Set<GrantedAuthority> authorities = new LinkedHashSet<>();
        for (String role : rawRoles) {
            String normalized = normalizeAuthority(role, prefix);
            authorities.add(new SimpleGrantedAuthority(normalized));
            if ("CIRCLE-ADMIN".equalsIgnoreCase(role) || "ROLE_CIRCLE-ADMIN".equalsIgnoreCase(normalized)) {
                authorities.add(new SimpleGrantedAuthority(AdminRoles.ROLE_ADMIN));
            }
        }
        return Set.copyOf(authorities);
    }

    private static String normalizeAuthority(String rawRole, String prefix) {
        String upperRole = rawRole.toUpperCase(Locale.ROOT);
        if (!StringUtils.hasText(prefix)) {
            return upperRole;
        }
        String upperPrefix = prefix.toUpperCase(Locale.ROOT);
        return upperRole.startsWith(upperPrefix) ? upperRole : upperPrefix + upperRole;
    }
}
