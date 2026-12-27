package com.circleup.media_service.security;

import com.circleup.media_service.config.GroupAuthorizationConfig;
import com.circleup.media_service.config.SecurityConfig;
import com.circleup.media_service.exception.AuthenticationRequiredException;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityBoundaryTest {

    private final ServletActorAuthenticationResolver authResolver = new ServletActorAuthenticationResolver();
    private final UnconfiguredGroupAuthorizationClient groupAuthorizationClient = new UnconfiguredGroupAuthorizationClient();

    @Test
    void rejectsMissingPrincipalAndDoesNotTrustRawHeaders() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-User-Id", "spoofed-user-123");

        assertThatThrownBy(() -> authResolver.resolveAuthenticatedUserId(request))
                .isInstanceOf(AuthenticationRequiredException.class);
    }

    @Test
    void rejectsBlankPrincipalName() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setUserPrincipal(() -> "   ");

        assertThatThrownBy(() -> authResolver.resolveAuthenticatedUserId(request))
                .isInstanceOf(AuthenticationRequiredException.class);
    }

    @Test
    void resolvesVerifiedPrincipalName() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setUserPrincipal(() -> "  user-42  ");

        assertThat(authResolver.resolveAuthenticatedUserId(request)).isEqualTo("user-42");
    }

    @Test
    void defaultGroupAuthorizationFailsClosedUntilContractIsConfigured() {
        assertThatThrownBy(() -> groupAuthorizationClient.verifyUploadPermission("group-1", "user-42"))
                .isInstanceOf(AuthorizationServiceException.class)
                .hasMessageContaining("not yet configured");

        assertThatThrownBy(() -> groupAuthorizationClient.verifyReadPermission("group-1", "user-42"))
                .isInstanceOf(AuthorizationServiceException.class)
                .hasMessageContaining("not yet configured");

        assertThatThrownBy(() -> groupAuthorizationClient.verifyWritePermission("group-1", "user-42"))
                .isInstanceOf(AuthorizationServiceException.class)
                .hasMessageContaining("not yet configured");
    }

    @Test
    void validatesActorUserIdLengthAndBlanknessConsistently() {
        assertThatThrownBy(() -> ActorIdentityValidator.validateAndNormalize(null))
                .isInstanceOf(AuthenticationRequiredException.class);
        assertThatThrownBy(() -> ActorIdentityValidator.validateAndNormalize("   "))
                .isInstanceOf(AuthenticationRequiredException.class);

        String valid100 = "a".repeat(100);
        assertThat(ActorIdentityValidator.validateAndNormalize("  " + valid100 + "  "))
                .isEqualTo(valid100);

        String tooLong101 = "a".repeat(101);
        assertThatThrownBy(() -> ActorIdentityValidator.validateAndNormalize(tooLong101))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("100");
    }

    @Test
    void unconfiguredJwtDecoderAndGroupAuthorizationConfigFailClosedByDefault() {
        new ApplicationContextRunner()
                .withUserConfiguration(SecurityConfig.class)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    JwtDecoder decoder = ctx.getBean(JwtDecoder.class);
                    assertThatThrownBy(() -> decoder.decode("eyJhbGciOiJSUzI1NiJ9.e30.sig"))
                            .isInstanceOf(BadJwtException.class);
                });

        new ApplicationContextRunner()
                .withUserConfiguration(GroupAuthorizationConfig.class)
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean(GroupAuthorizationClient.class))
                            .isInstanceOf(UnconfiguredGroupAuthorizationClient.class);
                });

        new ApplicationContextRunner()
                .withUserConfiguration(GroupAuthorizationConfig.class)
                .withPropertyValues(
                        "media.security.group-service.enabled=true",
                        "media.security.group-service.contract-verified=true",
                        "media.security.group-service.base-url=http://group-service:8083"
                )
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void publicKeyLocationSupportsValidRs256AndFailsClosedWhenMissingOrInvalid() throws Exception {
        ApplicationContextRunner baseRunner = new ApplicationContextRunner()
                .withUserConfiguration(SecurityConfig.class)
                .withBean(ObjectMapper.class, ObjectMapper::new);

        // Non-existent key file must fail startup closed
        baseRunner
                .withPropertyValues("spring.security.oauth2.resourceserver.jwt.public-key-location=file:/nonexistent/jwt-public.pem")
                .run(ctx -> assertThat(ctx).hasFailed());

        // Malformed PEM must fail startup closed
        Path invalidPem = Files.createTempFile("media-invalid-jwt-key-", ".pem");
        try {
            Files.writeString(invalidPem, "invalid-pem-contents", StandardCharsets.UTF_8);
            baseRunner
                    .withPropertyValues("spring.security.oauth2.resourceserver.jwt.public-key-location=" + invalidPem.toUri())
                    .run(ctx -> assertThat(ctx).hasFailed());
        } finally {
            Files.deleteIfExists(invalidPem);
        }

        // Valid RSA X.509 PEM builds a real RS256 JwtDecoder respecting MediaJwtProperties validators
        KeyPair trusted = generateRsaKeyPair();
        KeyPair untrusted = generateRsaKeyPair();
        Path validPem = Files.createTempFile("media-valid-jwt-key-", ".pem");
        try {
            String base64 = Base64.getMimeEncoder(64, new byte[]{'\n'})
                    .encodeToString(trusted.getPublic().getEncoded());
            Files.writeString(
                    validPem,
                    "-----BEGIN PUBLIC KEY-----\n" + base64 + "\n-----END PUBLIC KEY-----\n",
                    StandardCharsets.UTF_8
            );

            baseRunner
                    .withPropertyValues(
                            "spring.security.oauth2.resourceserver.jwt.public-key-location=" + validPem.toUri(),
                            "media.security.jwt.expected-issuer=https://identity.circleup.test"
                    )
                    .run(ctx -> {
                        assertThat(ctx).hasNotFailed();
                        JwtDecoder decoder = ctx.getBean(JwtDecoder.class);

                        String validToken = signJwt(trusted, "https://identity.circleup.test", "user-1",
                                Instant.now().plusSeconds(300));
                        Jwt decoded = decoder.decode(validToken);
                        assertThat(decoded.getSubject()).isEqualTo("user-1");

                        String untrustedToken = signJwt(untrusted, "https://identity.circleup.test", "user-1",
                                Instant.now().plusSeconds(300));
                        assertThatThrownBy(() -> decoder.decode(untrustedToken))
                                .isInstanceOf(BadJwtException.class);

                        String expiredToken = signJwt(trusted, "https://identity.circleup.test", "user-1",
                                Instant.now().minusSeconds(120));
                        assertThatThrownBy(() -> decoder.decode(expiredToken))
                                .isInstanceOf(JwtValidationException.class);
                    });
        } finally {
            Files.deleteIfExists(validPem);
        }
    }

    private static KeyPair generateRsaKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static String signJwt(KeyPair keyPair, String issuer, String subject, Instant expiresAt) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(subject)
                .issueTime(Date.from(Instant.now().minusSeconds(300)))
                .expirationTime(Date.from(expiresAt))
                .build();
        SignedJWT signedJwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        signedJwt.sign(new RSASSASigner((RSAPrivateKey) keyPair.getPrivate()));
        return signedJwt.serialize();
    }
}
