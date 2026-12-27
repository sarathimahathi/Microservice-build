package com.circleup.media_service.security;

import com.circleup.media_service.config.MediaJwtProperties;
import com.circleup.media_service.config.SecurityConfig;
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
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doNothing;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies Media Service configurable JWT role claim/prefix conversion, {@code expected-audience}
 * plus legacy {@code audience} fallback validation, and strict {@code ROLE_ADMIN} protection on
 * {@code /actuator/info}.
 */
class MediaJwtRoleConversionAndActuatorIntegrationTest {

    private static final KeyPair TRUSTED_KEY_PAIR = generateRsaKeyPair();
    private static final Path TEMP_PUBLIC_KEY_FILE = writePublicKeyPem(TRUSTED_KEY_PAIR);

    @AfterAll
    static void cleanupTempKeyFile() throws IOException {
        Files.deleteIfExists(TEMP_PUBLIC_KEY_FILE);
    }

    @Test
    void convertsUserModeratorAdminAlreadyPrefixedMissingUnknownAndAlternativeClaimsSafely() {
        SecurityConfig config = new SecurityConfig();

        MediaJwtProperties defaults = new MediaJwtProperties();
        JwtAuthenticationConverter defaultConverter = config.jwtAuthenticationConverter(defaults);

        AbstractAuthenticationToken userAuth = defaultConverter.convert(jwtWithClaims(Map.of("roles", List.of("USER"))));
        assertThat(authorities(userAuth)).containsExactly("ROLE_USER");

        AbstractAuthenticationToken modAuth = defaultConverter.convert(jwtWithClaims(Map.of("roles", List.of("MODERATOR"))));
        assertThat(authorities(modAuth)).containsExactly("ROLE_MODERATOR");

        AbstractAuthenticationToken adminAuth = defaultConverter.convert(jwtWithClaims(Map.of("roles", List.of("ADMIN"))));
        assertThat(authorities(adminAuth)).containsExactly("ROLE_ADMIN");

        AbstractAuthenticationToken circleAdminAuth = defaultConverter.convert(
                jwtWithClaims(Map.of("roles", List.of("circle-member", "circle-admin"))));
        assertThat(authorities(circleAdminAuth))
                .contains("ROLE_circle-member", "ROLE_circle-admin", "ROLE_ADMIN");

        AbstractAuthenticationToken alreadyPrefixed = defaultConverter.convert(
                jwtWithClaims(Map.of("roles", List.of("ROLE_USER", "role_MODERATOR"))));
        assertThat(authorities(alreadyPrefixed))
                .containsExactlyInAnyOrder("ROLE_USER", "ROLE_MODERATOR")
                .doesNotContain("ROLE_ROLE_USER");

        AbstractAuthenticationToken missingClaim = defaultConverter.convert(jwtWithClaims(Map.of()));
        assertThat(authorities(missingClaim)).isEmpty();

        AbstractAuthenticationToken unknownRole = defaultConverter.convert(
                jwtWithClaims(Map.of("roles", List.of("UNKNOWN_ROLE"))));
        assertThat(authorities(unknownRole))
                .containsExactly("ROLE_UNKNOWN_ROLE")
                .doesNotContain("ROLE_ADMIN", "ROLE_MODERATOR", "ROLE_USER");

        MediaJwtProperties customProps = new MediaJwtProperties();
        customProps.setRolesClaim("realm_roles");
        customProps.setRolePrefix("CIRCLE_");
        JwtAuthenticationConverter customConverter = config.jwtAuthenticationConverter(customProps);

        AbstractAuthenticationToken customClaimAuth = customConverter.convert(jwtWithClaims(Map.of(
                "roles", List.of("ADMIN"),
                "realm_roles", "MODERATOR CIRCLE_USER"
        )));
        assertThat(authorities(customClaimAuth))
                .containsExactlyInAnyOrder("CIRCLE_MODERATOR", "CIRCLE_USER")
                .doesNotContain("CIRCLE_ADMIN", "ROLE_ADMIN");

        MediaJwtProperties disabledClaimProps = new MediaJwtProperties();
        disabledClaimProps.setRolesClaim("");
        JwtAuthenticationConverter failClosedConverter = config.jwtAuthenticationConverter(disabledClaimProps);
        assertThat(authorities(failClosedConverter.convert(jwtWithClaims(Map.of("roles", List.of("ADMIN"))))))
                .isEmpty();
    }

    @Nested
    @SpringBootTest(properties = {
        "media.processing.scheduler-enabled=false",
        "media.upload.cleanup-enabled=false",
        "media.security.jwt.expected-issuer=https://identity.circleup.test",
        "media.security.jwt.expected-audience=circleup-media-expected",
        "media.security.jwt.audience=circleup-media-legacy-ignored",
        "media.security.jwt.roles-claim=custom_roles",
        "media.security.jwt.role-prefix=ROLE_"
    })
    @DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
    class ConfiguredClaimAndExpectedAudienceIntegrationTest {

        @Autowired
        private WebApplicationContext webApplicationContext;

        @Autowired
        private JwtDecoder jwtDecoder;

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

        @BeforeEach
        void setUp() {
            mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                    .apply(springSecurity())
                    .build();
        }

        @Test
        void enforcesExpectedAudienceCustomClaimAndAdminOnlyActuatorInfo() throws Exception {
            String wrongAudToken = signJwt(
                    "user-1",
                    "https://identity.circleup.test",
                    List.of("circleup-media-legacy-ignored"),
                    "custom_roles",
                    List.of("ADMIN")
            );
            assertThatThrownBy(() -> jwtDecoder.decode(wrongAudToken))
                    .isInstanceOf(JwtValidationException.class);

            String userToken = signJwt(
                    "user-1",
                    "https://identity.circleup.test",
                    List.of("circleup-media-expected"),
                    "custom_roles",
                    List.of("ROLE_USER")
            );
            String modToken = signJwt(
                    "mod-1",
                    "https://identity.circleup.test",
                    List.of("circleup-media-expected"),
                    "custom_roles",
                    List.of("MODERATOR")
            );
            String unknownToken = signJwt(
                    "stranger-1",
                    "https://identity.circleup.test",
                    List.of("circleup-media-expected"),
                    "custom_roles",
                    List.of("UNKNOWN_ROLE")
            );
            String missingClaimToken = signJwt(
                    "nomap-1",
                    "https://identity.circleup.test",
                    List.of("circleup-media-expected"),
                    null,
                    null
            );
            String adminToken = signJwt(
                    "admin-1",
                    "https://identity.circleup.test",
                    List.of("circleup-media-expected"),
                    "custom_roles",
                    List.of("ADMIN")
            );

            // Health remains publicly accessible
            mockMvc.perform(get("/actuator/health/readiness"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"));

            // Actuator info denies unauthenticated, USER, MODERATOR, UNKNOWN_ROLE, and missing claim
            mockMvc.perform(get("/actuator/info"))
                    .andExpect(status().isUnauthorized());
            mockMvc.perform(get("/actuator/info").header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/actuator/info").header(HttpHeaders.AUTHORIZATION, "Bearer " + modToken))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/actuator/info").header(HttpHeaders.AUTHORIZATION, "Bearer " + unknownToken))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/actuator/info").header(HttpHeaders.AUTHORIZATION, "Bearer " + missingClaimToken))
                    .andExpect(status().isForbidden());

            // ADMIN is permitted on /actuator/info with no duplicate ROLE_ROLE_ prefix
            mockMvc.perform(get("/actuator/info").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(authenticated().withAuthentication(auth ->
                            assertThat(authorities(auth)).containsExactly("ROLE_ADMIN")));

            // Standard API route verifies ROLE_USER without ROLE_ROLE_USER duplication
            String groupId = "role-map-" + UUID.randomUUID();
            doNothing().when(groupAuthorizationClient).verifyReadPermission(groupId, "user-1");
            mockMvc.perform(get("/api/v1/groups/{groupId}/media", groupId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                    .andExpect(status().isOk())
                    .andExpect(authenticated().withAuthentication(auth ->
                            assertThat(authorities(auth))
                                    .containsExactly("ROLE_USER")
                                    .doesNotContain("ROLE_ROLE_USER")));
        }
    }

    @Nested
    @SpringBootTest(properties = {
        "media.processing.scheduler-enabled=false",
        "media.upload.cleanup-enabled=false",
        "media.security.jwt.expected-issuer=https://identity.circleup.test",
        "media.security.jwt.expected-audience=",
        "media.security.jwt.audience=circleup-media-fallback"
    })
    @DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
    class LegacyAudienceFallbackIntegrationTest {

        @Autowired
        private JwtDecoder jwtDecoder;

        @DynamicPropertySource
        static void registerPublicKeyProperty(DynamicPropertyRegistry registry) {
            registry.add(
                    "spring.security.oauth2.resourceserver.jwt.public-key-location",
                    () -> TEMP_PUBLIC_KEY_FILE.toUri().toString()
            );
        }

        @Test
        void fallsBackToLegacyAudienceWhenExpectedAudienceIsBlank() throws Exception {
            String validFallback = signJwt(
                    "user-1",
                    "https://identity.circleup.test",
                    List.of("circleup-media-fallback"),
                    "roles",
                    List.of("USER")
            );
            assertThat(jwtDecoder.decode(validFallback).getSubject()).isEqualTo("user-1");

            String wrongAud = signJwt(
                    "user-1",
                    "https://identity.circleup.test",
                    List.of("other-aud"),
                    "roles",
                    List.of("USER")
            );
            assertThatThrownBy(() -> jwtDecoder.decode(wrongAud))
                    .isInstanceOf(JwtValidationException.class);
        }
    }

    private static List<String> authorities(AbstractAuthenticationToken token) {
        return token.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(authority -> !authority.startsWith("FACTOR_"))
                .toList();
    }

    private static List<String> authorities(org.springframework.security.core.Authentication auth) {
        return auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(authority -> !authority.startsWith("FACTOR_"))
                .toList();
    }

    private static Jwt jwtWithClaims(Map<String, Object> extraClaims) {
        Jwt.Builder builder = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .claim("sub", "user-42")
                .issuedAt(Instant.now().minusSeconds(60))
                .expiresAt(Instant.now().plusSeconds(300));
        extraClaims.forEach(builder::claim);
        return builder.build();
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
            Path path = Files.createTempFile("media-role-jwt-public-", ".pem");
            String base64 = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(keyPair.getPublic().getEncoded());
            String pem = "-----BEGIN PUBLIC KEY-----\n" + base64 + "\n-----END PUBLIC KEY-----\n";
            Files.writeString(path, pem, StandardCharsets.UTF_8);
            return path;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed writing temporary RSA public key PEM", ex);
        }
    }

    private static String signJwt(
            String subject,
            String issuer,
            List<String> audience,
            String claimName,
            List<String> roles
    ) throws Exception {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .subject(subject)
                .issuer(issuer)
                .issueTime(Date.from(Instant.now().minusSeconds(300)))
                .expirationTime(Date.from(Instant.now().plusSeconds(300)));
        if (audience != null && !audience.isEmpty()) {
            builder.audience(audience);
        }
        if (claimName != null && roles != null) {
            builder.claim(claimName, roles);
        }
        SignedJWT signedJwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), builder.build());
        signedJwt.sign(new RSASSASigner((RSAPrivateKey) TRUSTED_KEY_PAIR.getPrivate()));
        return signedJwt.serialize();
    }
}
