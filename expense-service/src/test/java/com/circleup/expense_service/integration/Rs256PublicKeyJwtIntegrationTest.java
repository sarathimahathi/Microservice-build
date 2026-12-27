package com.circleup.expense_service.integration;

import com.circleup.expense_service.config.SecurityConfig;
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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies Expense Service RS256 public-key JWT verification via
 * {@code spring.security.oauth2.resourceserver.jwt.public-key-location} and fail-closed startup/decoder
 * behavior when key configuration is missing or invalid.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class Rs256PublicKeyJwtIntegrationTest {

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
    void acceptsValidRs256JwtAndPreservesSubjectAndScopeConversion() throws Exception {
        String token = signJwt(TRUSTED_KEY_PAIR, "expense-user-1", Instant.now().plusSeconds(300), "expense.read");

        // Group Service remains intentionally disabled (503), proving JWT auth succeeded and reached service layer.
        mockMvc.perform(get("/api/v1/groups/{groupId}/balances", "group-1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(authenticated().withAuthentication(auth -> {
                    assertThat(auth.getName()).isEqualTo("expense-user-1");
                    assertThat(auth.getAuthorities())
                            .extracting(GrantedAuthority::getAuthority)
                            .contains("SCOPE_expense.read");
                }));
    }

    @Test
    void rejectsMissingExpiredTamperedAndUntrustedRs256Jwts() throws Exception {
        // Missing bearer token
        mockMvc.perform(get("/api/v1/groups/{groupId}/balances", "group-1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Authentication is required"));

        // Expired token
        String expired = signJwt(TRUSTED_KEY_PAIR, "expense-user-1", Instant.now().minusSeconds(120), "expense.read");
        mockMvc.perform(get("/api/v1/groups/{groupId}/balances", "group-1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expired))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Signed by untrusted RSA private key
        String untrusted = signJwt(UNTRUSTED_KEY_PAIR, "expense-user-1", Instant.now().plusSeconds(300), "expense.read");
        mockMvc.perform(get("/api/v1/groups/{groupId}/balances", "group-1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + untrusted))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Tampered signature segment of an otherwise valid token
        String valid = signJwt(TRUSTED_KEY_PAIR, "expense-user-1", Instant.now().plusSeconds(300), "expense.read");
        String tampered = tamperSignature(valid);
        mockMvc.perform(get("/api/v1/groups/{groupId}/balances", "group-1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tampered))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void missingOrInvalidPublicKeyConfigurationFailsClosed() throws IOException {
        ApplicationContextRunner baseRunner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(OAuth2ResourceServerAutoConfiguration.class))
                .withUserConfiguration(SecurityConfig.class)
                .withBean(ObjectMapper.class, ObjectMapper::new);

        // Blank/unconfigured key activates failClosedJwtDecoder
        baseRunner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            JwtDecoder decoder = ctx.getBean(JwtDecoder.class);
            assertThatThrownBy(() -> decoder.decode("eyJhbGciOiJSUzI1NiJ9.e30.sig"))
                    .isInstanceOf(BadJwtException.class);
        });

        // Non-existent public key path fails startup closed
        baseRunner
                .withPropertyValues("spring.security.oauth2.resourceserver.jwt.public-key-location=file:/nonexistent/jwt-public.pem")
                .run(ctx -> assertThat(ctx).hasFailed());

        // Malformed PEM file fails startup closed
        Path invalidPem = Files.createTempFile("expense-invalid-jwt-key-", ".pem");
        try {
            Files.writeString(invalidPem, "not-a-valid-pem", StandardCharsets.UTF_8);
            baseRunner
                    .withPropertyValues("spring.security.oauth2.resourceserver.jwt.public-key-location=" + invalidPem.toUri())
                    .run(ctx -> assertThat(ctx).hasFailed());
        } finally {
            Files.deleteIfExists(invalidPem);
        }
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
            Path path = Files.createTempFile("expense-jwt-public-", ".pem");
            String base64 = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(keyPair.getPublic().getEncoded());
            String pem = "-----BEGIN PUBLIC KEY-----\n" + base64 + "\n-----END PUBLIC KEY-----\n";
            Files.writeString(path, pem, StandardCharsets.UTF_8);
            return path;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed writing temporary RSA public key PEM", ex);
        }
    }

    private static String signJwt(KeyPair keyPair, String subject, Instant expiresAt, String scope) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(subject)
                .issueTime(Date.from(Instant.now().minusSeconds(300)))
                .expirationTime(Date.from(expiresAt))
                .claim("scope", scope)
                .build();
        SignedJWT signedJwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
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
