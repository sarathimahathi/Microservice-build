package com.circleup.media_service.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Optional contract-driven JWT validation settings for Media Service.
 * Issuer URI, JWK Set URI, and expected audience must come from environment configuration;
 * no identity provider URLs or signing keys are hardcoded.
 */
@ConfigurationProperties(prefix = "media.security.jwt")
public class MediaJwtProperties {

    /**
     * Optional expected JWT {@code iss} claim value. Defaults to
     * {@code spring.security.oauth2.resourceserver.jwt.issuer-uri} when blank.
     */
    private String expectedIssuer = "";

    /**
     * Optional expected JWT {@code aud} claim entry when required by the Identity contract.
     */
    private String audience = "";

    public String getExpectedIssuer() {
        return expectedIssuer;
    }

    public void setExpectedIssuer(String expectedIssuer) {
        this.expectedIssuer = expectedIssuer;
    }

    public String getAudience() {
        return audience;
    }

    public void setAudience(String audience) {
        this.audience = audience;
    }
}
