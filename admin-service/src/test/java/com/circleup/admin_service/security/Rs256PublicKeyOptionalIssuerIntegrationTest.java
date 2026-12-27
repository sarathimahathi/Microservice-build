package com.circleup.admin_service.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.circleup.admin_service.PostgresTestcontainersConfig;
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
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Verifies that leaving {@code expected-issuer} and {@code expected-audience} blank preserves
 * existing local-development RS256 public-key authentication without requiring an {@code iss} claim.
 */
@SpringBootTest(properties = {
    "circleup.security.jwt.roles-claim=roles",
    "circleup.security.jwt.role-prefix=ROLE_"
})
@AutoConfigureMockMvc
@Import({
    PostgresTestcontainersConfig.class,
    TestSecurityProbeController.class
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class Rs256PublicKeyOptionalIssuerIntegrationTest {

    private static final KeyPair TRUSTED_KEY_PAIR = generateRsaKeyPair();
    private static final Path TEMP_PUBLIC_KEY_FILE = writePublicKeyPem(TRUSTED_KEY_PAIR);

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void registerPublicKeyProperty(DynamicPropertyRegistry registry) {
        registry.add(
                "spring.security.oauth2.resourceserver.jwt.public-key-location",
                () -> TEMP_PUBLIC_KEY_FILE.toUri().toString()
        );
    }

    @AfterAll
    static void cleanupTempKeyFile() throws IOException {
        Files.deleteIfExists(TEMP_PUBLIC_KEY_FILE);
    }

    @Test
    void emptyExpectedIssuerPreservesLocalDevBehaviorWhileRejectingExpiredTokens() throws Exception {
        String tokenWithoutIssuer = signJwt(
                TRUSTED_KEY_PAIR,
                null,
                "local-admin-1",
                Instant.now().plusSeconds(300)
        );
        mockMvc.perform(get("/api/v1/admin/probe")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenWithoutIssuer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("local-admin-1"));

        String tokenWithAnyIssuer = signJwt(
                TRUSTED_KEY_PAIR,
                "https://local-dev-any-issuer.circleup.test",
                "local-admin-2",
                Instant.now().plusSeconds(300)
        );
        mockMvc.perform(get("/api/v1/admin/probe")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenWithAnyIssuer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("local-admin-2"));

        String expiredToken = signJwt(
                TRUSTED_KEY_PAIR,
                null,
                "local-admin-1",
                Instant.now().minusSeconds(120)
        );
        mockMvc.perform(get("/api/v1/admin/probe")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    private static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed generating test RSA key pair", ex);
        }
    }

    private static Path writePublicKeyPem(KeyPair keyPair) {
        try {
            Path temp = Files.createTempFile("admin-jwt-optional-iss-", ".pem");
            String base64 = Base64.getMimeEncoder(64, new byte[]{'\n'})
                    .encodeToString(keyPair.getPublic().getEncoded());
            Files.writeString(
                    temp,
                    "-----BEGIN PUBLIC KEY-----\n" + base64 + "\n-----END PUBLIC KEY-----\n",
                    StandardCharsets.UTF_8
            );
            return temp;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed writing test RSA public key", ex);
        }
    }

    private static String signJwt(
            KeyPair keyPair,
            String issuer,
            String subject,
            Instant expiresAt
    ) throws Exception {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .subject(subject)
                .issueTime(Date.from(Instant.now().minusSeconds(60)))
                .expirationTime(Date.from(expiresAt))
                .claim("roles", List.of("ADMIN"));
        if (issuer != null) {
            builder.issuer(issuer);
        }

        SignedJWT signedJwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), builder.build());
        signedJwt.sign(new RSASSASigner((RSAPrivateKey) keyPair.getPrivate()));
        return signedJwt.serialize();
    }
}
