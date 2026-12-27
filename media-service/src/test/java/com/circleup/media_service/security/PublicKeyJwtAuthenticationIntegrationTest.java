package com.circleup.media_service.security;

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
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full-stack integration test exercising {@code SecurityConfig.mediaJwtDecoder} directly via
 * {@code spring.security.oauth2.resourceserver.jwt.public-key-location} (without overriding JwtDecoder).
 */
@SpringBootTest(properties = {
    "media.processing.scheduler-enabled=false",
    "media.upload.cleanup-enabled=false"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PublicKeyJwtAuthenticationIntegrationTest {

    private static final KeyPair TRUSTED_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair UNTRUSTED_KEY_PAIR = generateRsaKeyPair();
    private static final Path TEMP_PUBLIC_KEY_FILE = writePublicKeyPem(TRUSTED_KEY_PAIR);

    @Autowired
    private WebApplicationContext webApplicationContext;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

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

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
    }

    @Test
    void acceptsValidRs256JwtFromPublicKeyLocationAndPreservesRoleConversion() throws Exception {
        String groupId = "pubkey-ok-" + UUID.randomUUID();
        doNothing().when(groupAuthorizationClient).verifyReadPermission(groupId, "media-user-99");

        String token = signJwt(
                TRUSTED_KEY_PAIR,
                "media-user-99",
                Instant.now().plusSeconds(300),
                List.of("circle-member", "moderator")
        );

        mockMvc.perform(get("/api/v1/groups/{groupId}/media", groupId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(authenticated().withAuthentication(auth -> {
                    assertThat(auth.getName()).isEqualTo("media-user-99");
                    assertThat(auth.getAuthorities())
                            .extracting(GrantedAuthority::getAuthority)
                            .contains("ROLE_circle-member", "ROLE_moderator");
                }));

        verify(groupAuthorizationClient).verifyReadPermission(groupId, "media-user-99");
    }

    @Test
    void rejectsMissingExpiredTamperedAndUntrustedJwtsWhenPublicKeyConfigured() throws Exception {
        String groupId = "pubkey-reject-" + UUID.randomUUID();

        // Missing bearer token
        mockMvc.perform(get("/api/v1/groups/{groupId}/media", groupId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Expired token
        String expired = signJwt(TRUSTED_KEY_PAIR, "media-user-99", Instant.now().minusSeconds(120), List.of("USER"));
        mockMvc.perform(get("/api/v1/groups/{groupId}/media", groupId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expired))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Untrusted signing key
        String untrusted = signJwt(UNTRUSTED_KEY_PAIR, "media-user-99", Instant.now().plusSeconds(300), List.of("USER"));
        mockMvc.perform(get("/api/v1/groups/{groupId}/media", groupId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + untrusted))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Tampered signature bytes
        String valid = signJwt(TRUSTED_KEY_PAIR, "media-user-99", Instant.now().plusSeconds(300), List.of("USER"));
        String tampered = tamperSignature(valid);
        mockMvc.perform(get("/api/v1/groups/{groupId}/media", groupId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tampered))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        verifyNoInteractions(groupAuthorizationClient);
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
            Path path = Files.createTempFile("media-jwt-public-", ".pem");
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
            String subject,
            Instant expiresAt,
            List<String> roles
    ) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(subject)
                .issueTime(Date.from(Instant.now().minusSeconds(300)))
                .expirationTime(Date.from(expiresAt))
                .claim("roles", roles)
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
