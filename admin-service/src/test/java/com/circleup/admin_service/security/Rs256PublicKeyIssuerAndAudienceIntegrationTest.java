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
 * Verifies Admin Service {@code public-key-location} JwtDecoder and configurable
 * {@code expected-issuer} / {@code expected-audience} claim enforcement end-to-end.
 */
@SpringBootTest(properties = {
    "circleup.security.jwt.expected-issuer=https://identity.circleup.test",
    "circleup.security.jwt.expected-audience=circleup-admin",
    "circleup.security.jwt.roles-claim=roles",
    "circleup.security.jwt.role-prefix=ROLE_"
})
@AutoConfigureMockMvc
@Import({
    PostgresTestcontainersConfig.class,
    TestSecurityProbeController.class
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class Rs256PublicKeyIssuerAndAudienceIntegrationTest {

    private static final String EXPECTED_ISSUER = "https://identity.circleup.test";
    private static final String EXPECTED_AUDIENCE = "circleup-admin";

    private static final KeyPair TRUSTED_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair UNTRUSTED_KEY_PAIR = generateRsaKeyPair();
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
    void acceptsValidIssuerAudienceSubjectRoleAndSignature() throws Exception {
        String validToken = signJwt(
                TRUSTED_KEY_PAIR,
                EXPECTED_ISSUER,
                List.of(EXPECTED_AUDIENCE),
                "admin-user-99",
                Instant.now().plusSeconds(300),
                List.of("ADMIN")
        );

        mockMvc.perform(get("/api/v1/admin/probe")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("admin-user-99"))
                .andExpect(jsonPath("$.authorities[0]").value("ROLE_ADMIN"));
    }

    @Test
    void rejectsWrongOrMissingIssuerWrongAudienceExpiredUntrustedTamperedAndInvalidSubject() throws Exception {
        // Wrong issuer
        String wrongIssuer = signJwt(
                TRUSTED_KEY_PAIR,
                "https://wrong-issuer.circleup.test",
                List.of(EXPECTED_AUDIENCE),
                "admin-user-99",
                Instant.now().plusSeconds(300),
                List.of("ADMIN")
        );
        performAndExpectUnauthorized(wrongIssuer);

        // Missing issuer when expected issuer is configured
        String missingIssuer = signJwt(
                TRUSTED_KEY_PAIR,
                null,
                List.of(EXPECTED_AUDIENCE),
                "admin-user-99",
                Instant.now().plusSeconds(300),
                List.of("ADMIN")
        );
        performAndExpectUnauthorized(missingIssuer);

        // Correct issuer + wrong audience
        String wrongAudience = signJwt(
                TRUSTED_KEY_PAIR,
                EXPECTED_ISSUER,
                List.of("circleup-expense-service"),
                "admin-user-99",
                Instant.now().plusSeconds(300),
                List.of("ADMIN")
        );
        performAndExpectUnauthorized(wrongAudience);

        // Expired token
        String expired = signJwt(
                TRUSTED_KEY_PAIR,
                EXPECTED_ISSUER,
                List.of(EXPECTED_AUDIENCE),
                "admin-user-99",
                Instant.now().minusSeconds(120),
                List.of("ADMIN")
        );
        performAndExpectUnauthorized(expired);

        // Untrusted signing key
        String untrusted = signJwt(
                UNTRUSTED_KEY_PAIR,
                EXPECTED_ISSUER,
                List.of(EXPECTED_AUDIENCE),
                "admin-user-99",
                Instant.now().plusSeconds(300),
                List.of("ADMIN")
        );
        performAndExpectUnauthorized(untrusted);

        // Tampered signature on trusted token
        String valid = signJwt(
                TRUSTED_KEY_PAIR,
                EXPECTED_ISSUER,
                List.of(EXPECTED_AUDIENCE),
                "admin-user-99",
                Instant.now().plusSeconds(300),
                List.of("ADMIN")
        );
        performAndExpectUnauthorized(tamperSignature(valid));

        // Blank subject
        String blankSubject = signJwt(
                TRUSTED_KEY_PAIR,
                EXPECTED_ISSUER,
                List.of(EXPECTED_AUDIENCE),
                "   ",
                Instant.now().plusSeconds(300),
                List.of("ADMIN")
        );
        performAndExpectUnauthorized(blankSubject);

        // Missing subject
        String missingSubject = signJwt(
                TRUSTED_KEY_PAIR,
                EXPECTED_ISSUER,
                List.of(EXPECTED_AUDIENCE),
                null,
                Instant.now().plusSeconds(300),
                List.of("ADMIN")
        );
        performAndExpectUnauthorized(missingSubject);
    }

    private void performAndExpectUnauthorized(String bearerToken) throws Exception {
        mockMvc.perform(get("/api/v1/admin/probe")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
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
            Path temp = Files.createTempFile("admin-jwt-iss-aud-", ".pem");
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
            List<String> audience,
            String subject,
            Instant expiresAt,
            List<String> roles
    ) throws Exception {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issueTime(Date.from(Instant.now().minusSeconds(60)))
                .expirationTime(Date.from(expiresAt))
                .claim("roles", roles);
        if (issuer != null) {
            builder.issuer(issuer);
        }
        if (audience != null) {
            builder.audience(audience);
        }
        if (subject != null) {
            builder.subject(subject);
        }

        SignedJWT signedJwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), builder.build());
        signedJwt.sign(new RSASSASigner((RSAPrivateKey) keyPair.getPrivate()));
        return signedJwt.serialize();
    }

    private static String tamperSignature(String jwt) {
        String[] parts = jwt.split("\\.");
        String sig = parts[2];
        char flipped = sig.charAt(0) == 'A' ? 'B' : 'A';
        return parts[0] + "." + parts[1] + "." + flipped + sig.substring(1);
    }
}
