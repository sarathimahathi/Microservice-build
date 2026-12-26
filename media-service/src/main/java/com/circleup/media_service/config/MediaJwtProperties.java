package com.circleup.media_service.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Contract-driven JWT validation and authority mapping settings for Media Service.
 * Issuer URI, JWK Set URI, expected audience, and role claim mapping come from environment
 * configuration; no identity provider URLs or signing keys are hardcoded.
 */
@ConfigurationProperties(prefix = "media.security.jwt")
public class MediaJwtProperties {

    /**
     * Optional expected JWT {@code iss} claim value. Defaults to
     * {@code spring.security.oauth2.resourceserver.jwt.issuer-uri} when blank.
     */
    private String expectedIssuer = "";

    /**
     * Preferred expected JWT {@code aud} claim entry configured via {@code JWT_EXPECTED_AUDIENCE}.
     */
    private String expectedAudience = "";

    /**
     * Backward-compatible fallback expected JWT {@code aud} claim entry configured via {@code JWT_AUDIENCE}.
     */
    private String audience = "";

    /**
     * Claim carrying role or authority values (defaults to {@code roles} to preserve local dev tokens).
     */
    private String rolesClaim = "roles";

    /**
     * Authority prefix applied to extracted role names without duplicating existing prefixes.
     */
    private String rolePrefix = "ROLE_";

    public String getExpectedIssuer() {
        return expectedIssuer;
    }

    public void setExpectedIssuer(String expectedIssuer) {
        this.expectedIssuer = expectedIssuer != null ? expectedIssuer : "";
    }

    public String getExpectedAudience() {
        return expectedAudience;
    }

    public void setExpectedAudience(String expectedAudience) {
        this.expectedAudience = expectedAudience != null ? expectedAudience : "";
    }

    public String getAudience() {
        return audience;
    }

    public void setAudience(String audience) {
        this.audience = audience != null ? audience : "";
    }

    public String getRolesClaim() {
        return rolesClaim;
    }

    public void setRolesClaim(String rolesClaim) {
        this.rolesClaim = rolesClaim != null ? rolesClaim : "";
    }

    public String getRolePrefix() {
        return rolePrefix;
    }

    public void setRolePrefix(String rolePrefix) {
        this.rolePrefix = rolePrefix != null ? rolePrefix : "";
    }
}
