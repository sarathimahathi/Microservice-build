package com.circleup.expense_service.integration;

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
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies Expense Service configurable {@code expected-issuer} and {@code expected-audience}
 * JWT claim enforcement alongside RS256 public-key signature, expiration, and subject validation.
 */
@SpringBootTest(properties = {
    "circleup.security.jwt.expected-issuer=https://identity.circleup.test",
    "circleup.security.jwt.expected-audience=circleup-expense-service"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class Rs256IssuerAndAudienceJwtIntegrationTest {

    private static final String EXPECTED_ISSUER = "https://identity.circleup.test";
    private static final String EXPECTED_AUDIENCE = "circleup-expense-service";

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
    void acceptsValidIssuerAudienceSubjectAndSignature() throws Exception {
        String validToken = signJwt(
                TRUSTED_KEY_PAIR,
                EXPECTED_ISSUER,
                List.of(EXPECTED_AUDIENCE),
                "expense-user-99",
                Instant.now().plusSeconds(300),
                "expense.write"
        );

        // Fail-closed Group Service returns 503 after successful JWT authentication.
        mockMvc.perform(get("/api/v1/groups/{groupId}/balances", "group-1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(authenticated().withAuthentication(auth -> {
                    assertThat(auth.getName()).isEqualTo("expense-user-99");
                    assertThat(auth.getAuthorities())
                            .extracting(GrantedAuthority::getAuthority)
                            .contains("SCOPE_expense.write");
                }));
    }

    @Test
    void rejectsWrongOrMissingIssuerWrongOrMissingAudienceExpiredTamperedAndBlankSub() throws Exception {
        // Incorrect issuer
        String wrongIssuer = signJwt(
                TRUSTED_KEY_PAIR,
                "https://wrong-issuer.circleup.test",
                List.of(EXPECTED_AUDIENCE),
                "expense-user-99",
                Instant.now().plusSeconds(300),
                "expense.read"
        );
        performAndExpectUnauthorized(wrongIssuer);

        // Missing issuer
        String missingIssuer = signJwt(
                TRUSTED_KEY_PAIR,
                null,
                List.of(EXPECTED_AUDIENCE),
                "expense-user-99",
                Instant.now().plusSeconds(300),
                "expense.read"
        );
        performAndExpectUnauthorized(missingIssuer);

        // Incorrect audience
        String wrongAudience = signJwt(
                TRUSTED_KEY_PAIR,
                EXPECTED_ISSUER,
                List.of("circleup-media-service"),
                "expense-user-99",
                Instant.now().plusSeconds(300),
                "expense.read"
        );
        performAndExpectUnauthorized(wrongAudience);

        // Missing audience
        String missingAudience = signJwt(
                TRUSTED_KEY_PAIR,
                EXPECTED_ISSUER,
                null,
                "expense-user-99",
                Instant.now().plusSeconds(300),
                "expense.read"
        );
        performAndExpectUnauthorized(missingAudience);

        // Expired token with otherwise valid issuer and audience
        String expired = signJwt(
                TRUSTED_KEY_PAIR,
                EXPECTED_ISSUER,
                List.of(EXPECTED_AUDIENCE),
                "expense-user-99",
                Instant.now().minusSeconds(120),
                "expense.read"
        );
        performAndExpectUnauthorized(expired);

        // Tampered signature with otherwise valid issuer and audience
        String valid = signJwt(
                TRUSTED_KEY_PAIR,
                EXPECTED_ISSUER,
                List.of(EXPECTED_AUDIENCE),
                "expense-user-99",
                Instant.now().plusSeconds(300),
                "expense.read"
        );
        performAndExpectUnauthorized(tamperSignature(valid));

        // Blank subject with otherwise valid issuer and audience
        String blankSubject = signJwt(
                TRUSTED_KEY_PAIR,
                EXPECTED_ISSUER,
                List.of(EXPECTED_AUDIENCE),
                "   ",
                Instant.now().plusSeconds(300),
                "expense.read"
        );
        performAndExpectUnauthorized(blankSubject);
    }

    private void performAndExpectUnauthorized(String bearerToken) throws Exception {
        mockMvc.perform(get("/api/v1/groups/{groupId}/balances", "group-1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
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
            Path path = Files.createTempFile("expense-iss-aud-public-", ".pem");
            String base64 = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(keyPair.getPublic().getEncoded());
            String pem = "-----BEGIN PUBLIC KEY-----\n" + base64 + "\n-----END PUBLIC KEY-----\n";
            Files.writeString(path, pem, StandardCharsets.UTF_8);
            return path;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed writing temporary RSA public key PEM", ex);
        }
    }

    private static String signJwt(
            KeyPair keyPair,
            String issuer,
            List<String> audience,
            String subject,
            Instant expiresAt,
            String scope
    ) throws Exception {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .subject(subject)
                .issueTime(Date.from(Instant.now().minusSeconds(300)))
                .expirationTime(Date.from(expiresAt))
                .claim("scope", scope);
        if (issuer != null) {
            builder.issuer(issuer);
        }
        if (audience != null) {
            builder.audience(audience);
        }
        SignedJWT signedJwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), builder.build());
        signedJwt.sign(new RSASSASigner((RSAPrivateKey) keyPair.getPrivate()));
        return signedJwt.serialize();
    }

    private static String tamperSignature(String jwt) {
        String[] parts = jwt.split("\\.");
        String sig = parts[2];
        char flipped = sig.charAt(0) == 'a' ? 'b' : 'a';
        return parts[0] + "." + parts[1] + "." + flipped + sig.substring(1);
    }
}
