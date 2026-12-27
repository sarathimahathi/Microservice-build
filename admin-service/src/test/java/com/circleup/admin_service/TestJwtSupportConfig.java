package com.circleup.admin_service;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * Test-only ephemeral RSA keypair configuration for exercising real RS256 JWT
 * signature and expiration verification without weakening production security.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestJwtSupportConfig {

    private static final KeyPair TEST_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair UNTRUSTED_KEY_PAIR = generateRsaKeyPair();

    private static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("RSA KeyPairGenerator unavailable", ex);
        }
    }

    @Bean
    JwtDecoder testJwtDecoder() {
        return NimbusJwtDecoder.withPublicKey((RSAPublicKey) TEST_KEY_PAIR.getPublic()).build();
    }

    @Bean
    TestJwtTokenFactory testJwtTokenFactory() {
        JwtEncoder trustedEncoder = NimbusJwtEncoder.withKeyPair(
                (RSAPublicKey) TEST_KEY_PAIR.getPublic(),
                (RSAPrivateKey) TEST_KEY_PAIR.getPrivate()
        ).build();
        JwtEncoder untrustedEncoder = NimbusJwtEncoder.withKeyPair(
                (RSAPublicKey) UNTRUSTED_KEY_PAIR.getPublic(),
                (RSAPrivateKey) UNTRUSTED_KEY_PAIR.getPrivate()
        ).build();
        return new TestJwtTokenFactory(trustedEncoder, untrustedEncoder);
    }

    public static final class TestJwtTokenFactory {

        private final JwtEncoder trustedEncoder;
        private final JwtEncoder untrustedEncoder;

        TestJwtTokenFactory(JwtEncoder trustedEncoder, JwtEncoder untrustedEncoder) {
            this.trustedEncoder = trustedEncoder;
            this.untrustedEncoder = untrustedEncoder;
        }

        public String createToken(String subject, Map<String, Object> extraClaims) {
            return encode(trustedEncoder, subject, Instant.now().plusSeconds(300), List.of(), extraClaims);
        }

        public String createTokenWithAudience(
                String subject,
                List<String> audience,
                Map<String, Object> extraClaims
        ) {
            return encode(trustedEncoder, subject, Instant.now().plusSeconds(300), audience, extraClaims);
        }

        public String createExpiredToken(String subject, Map<String, Object> extraClaims) {
            return encode(trustedEncoder, subject, Instant.now().minusSeconds(120), List.of(), extraClaims);
        }

        public String createUntrustedToken(String subject, Map<String, Object> extraClaims) {
            return encode(untrustedEncoder, subject, Instant.now().plusSeconds(300), List.of(), extraClaims);
        }

        private static String encode(
                JwtEncoder encoder,
                String subject,
                Instant expiresAt,
                List<String> audience,
                Map<String, Object> extraClaims
        ) {
            Instant issuedAt = expiresAt.minusSeconds(600);
            JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                    .issuer("https://test-identity.circleup.local")
                    .issuedAt(issuedAt)
                    .expiresAt(expiresAt);

            if (subject != null) {
                claims.subject(subject);
            }
            if (audience != null && !audience.isEmpty()) {
                claims.audience(audience);
            }
            if (extraClaims != null) {
                extraClaims.forEach(claims::claim);
            }

            JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).build();
            return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
        }
    }
}
