package com.circleup.media_service.security;

import com.circleup.media_service.config.SecurityConfig;
import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.entity.MediaThumbnail;
import com.circleup.media_service.entity.ScanStatus;
import com.circleup.media_service.entity.ThumbnailStatus;
import com.circleup.media_service.entity.ThumbnailVariant;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.service.MinioStorageService;
import com.circleup.media_service.service.UploadSessionService;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.SocketTimeoutException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full-stack Spring Security OAuth2 Resource Server JWT tests using real RSA-signed bearer tokens
 * through {@link SecurityConfig}'s stateless filter chain, validator rules, and group authorization.
 */
@SpringBootTest(properties = {
    "media.processing.scheduler-enabled=false",
    "media.upload.cleanup-enabled=false"
})
class JwtAuthenticationIntegrationTest {

    private static final String TEST_ISSUER = "https://identity.circleup.test";
    private static final String TEST_AUDIENCE = "circleup-media-service";

    private static final KeyPair TRUSTED_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair UNTRUSTED_KEY_PAIR = generateRsaKeyPair();

    @TestConfiguration
    static class TestJwtDecoderConfig {
        @Bean
        @Primary
        JwtDecoder testRsaJwtDecoder() {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) TRUSTED_KEY_PAIR.getPublic()).build();
            decoder.setJwtValidator(SecurityConfig.createJwtValidator(TEST_ISSUER, TEST_AUDIENCE));
            return decoder;
        }
    }

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private UploadSessionService uploadSessionService;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private MediaThumbnailRepository mediaThumbnailRepository;

    @Autowired
    private UploadSessionRepository uploadSessionRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private StorageUsageRepository storageUsageRepository;

    @Autowired
    private MediaAuditLogRepository mediaAuditLogRepository;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

    @MockitoBean
    private MinioStorageService minioStorageService;

    private MockMvc mockMvc;
    private final List<String> groupsToCleanup = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
    }

    @AfterEach
    void cleanupTestRecords() {
        for (String groupId : groupsToCleanup) {
            mediaAuditLogRepository.deleteAll(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(groupId));
            List<MediaAsset> assets = new ArrayList<>();
            for (MediaStatus status : MediaStatus.values()) {
                assets.addAll(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(groupId, status));
            }
            for (MediaAsset asset : assets) {
                mediaThumbnailRepository.deleteAll(mediaThumbnailRepository.findByMediaAssetId(asset.getId()));
                outboxEventRepository.deleteAll(
                        outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                                "MEDIA_ASSET", asset.getId()));
                uploadSessionRepository.deleteAll(
                        uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(asset.getId()));
            }
            mediaAssetRepository.deleteAll(assets);
            storageUsageRepository.findByGroupId(groupId).ifPresent(storageUsageRepository::delete);
        }
        groupsToCleanup.clear();
    }

    @Test
    void acceptsValidSignedJwtAndExecutesUploadCompletionGalleryAndDownload() throws Exception {
        String groupId = newTestGroup("jwt-ok");
        String actor = "jwt-user-42";
        String token = signJwt(TRUSTED_KEY_PAIR, TEST_ISSUER, List.of(TEST_AUDIENCE), actor,
                Instant.now().plusSeconds(300));
        String key = "groups/" + groupId + "/originals/" + UUID.randomUUID();

        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, actor);
        doNothing().when(groupAuthorizationClient).verifyReadPermission(groupId, actor);
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/originals")).thenReturn(key);
        when(minioStorageService.generatePresignedPostUpload(
                eq(key), eq("image/png"), eq(1L), anyLong(), any(Duration.class)))
                .thenReturn(new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media", Map.of("key", key)));
        when(minioStorageService.statObject(key))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(2048L, "image/png", "\"e\"", null));
        when(minioStorageService.objectExists(key)).thenReturn(true);
        when(minioStorageService.getPresignedUrlExpirySeconds()).thenReturn(300);
        when(minioStorageService.generatePresignedGetUrl(eq(key), any(Duration.class)))
                .thenReturn("http://localhost:9000/signed-download");

        // 1. Upload intent via Bearer JWT -> Principal.getName() comes from verified JWT sub
        String uploadResp = mockMvc.perform(post("/api/v1/groups/" + groupId + "/media/uploads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("X-User-Id", "spoofed-header-ignored")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalFilename\":\"pic.png\",\"contentType\":\"image/png\",\"expectedSizeBytes\":2048}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.groupId").value(groupId))
                .andReturn()
                .getResponse()
                .getContentAsString();

        verify(groupAuthorizationClient).verifyUploadPermission(groupId, actor);

        // Extract mediaAssetId from response via repository lookup for clean completion + retrieval verification
        MediaAsset pending = mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(groupId, MediaStatus.PENDING_UPLOAD)
                .getFirst();
        assertThat(uploadResp).contains(pending.getId().toString());

        // 2. Completion via Bearer JWT
        mockMvc.perform(post("/api/v1/media/" + pending.getId() + "/complete")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mediaStatus").value("UPLOADED"));

        // Mark asset READY + CLEAN so gallery & download retrieval endpoints expose it
        MediaAsset uploaded = mediaAssetRepository.findById(pending.getId()).orElseThrow();
        uploaded.setStatus(MediaStatus.READY);
        uploaded.setScanStatus(ScanStatus.CLEAN);
        uploaded.setWidth(800);
        uploaded.setHeight(600);
        mediaAssetRepository.saveAndFlush(uploaded);
        MediaThumbnail thumb = new MediaThumbnail();
        thumb.setMediaAsset(uploaded);
        thumb.setVariant(ThumbnailVariant.SMALL);
        thumb.setObjectKey("groups/" + groupId + "/thumbnails/" + uploaded.getId() + "/small");
        thumb.setBucketName("circleup-media");
        thumb.setContentType("image/png");
        thumb.setWidth(200);
        thumb.setHeight(150);
        thumb.setSizeBytes(512L);
        thumb.setStatus(ThumbnailStatus.READY);
        mediaThumbnailRepository.saveAndFlush(thumb);

        // 3. Gallery + Download via Bearer JWT
        mockMvc.perform(get("/api/v1/groups/" + groupId + "/media")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].uploadedBy").value(actor));

        mockMvc.perform(get("/api/v1/media/" + uploaded.getId() + "/download")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.downloadUrl").value("http://localhost:9000/signed-download"));
    }

    @Test
    void rejectsMissingExpiredBadSignatureBadIssuerBadAudienceAndBlankSubjectJwts() throws Exception {
        String groupId = newTestGroup("jwt-invalid");
        String body = "{\"originalFilename\":\"pic.png\",\"contentType\":\"image/png\",\"expectedSizeBytes\":1024}";

        // Missing JWT (even with spoofed header)
        mockMvc.perform(post("/api/v1/groups/" + groupId + "/media/uploads")
                        .header("X-User-Id", "spoofed-admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Expired JWT (past 60s default clock skew)
        String expired = signJwt(TRUSTED_KEY_PAIR, TEST_ISSUER, List.of(TEST_AUDIENCE), "user-1",
                Instant.now().minusSeconds(120));
        mockMvc.perform(post("/api/v1/groups/" + groupId + "/media/uploads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expired)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Invalid signature (signed with untrusted private key)
        String badSignature = signJwt(UNTRUSTED_KEY_PAIR, TEST_ISSUER, List.of(TEST_AUDIENCE), "user-1",
                Instant.now().plusSeconds(300));
        mockMvc.perform(post("/api/v1/groups/" + groupId + "/media/uploads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + badSignature)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        // Invalid issuer
        String badIssuer = signJwt(TRUSTED_KEY_PAIR, "https://untrusted-issuer.example", List.of(TEST_AUDIENCE),
                "user-1", Instant.now().plusSeconds(300));
        mockMvc.perform(post("/api/v1/groups/" + groupId + "/media/uploads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + badIssuer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        // Invalid audience
        String badAudience = signJwt(TRUSTED_KEY_PAIR, TEST_ISSUER, List.of("other-service"),
                "user-1", Instant.now().plusSeconds(300));
        mockMvc.perform(post("/api/v1/groups/" + groupId + "/media/uploads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + badAudience)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        // Blank subject
        String blankSub = signJwt(TRUSTED_KEY_PAIR, TEST_ISSUER, List.of(TEST_AUDIENCE),
                "   ", Instant.now().plusSeconds(300));
        mockMvc.perform(post("/api/v1/groups/" + groupId + "/media/uploads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + blankSub)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(groupAuthorizationClient, minioStorageService);
    }

    @Test
    void mapsGroupDenialTimeoutUnavailableAndRequiresJwtForOpenApiByDefault() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().is(not(401)))
                .andExpect(status().is(not(403)));
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        String badSignature = signJwt(UNTRUSTED_KEY_PAIR, TEST_ISSUER, List.of(TEST_AUDIENCE), "user-7",
                Instant.now().plusSeconds(300));
        mockMvc.perform(get("/v3/api-docs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + badSignature))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/swagger-ui/index.html")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + badSignature))
                .andExpect(status().isUnauthorized());

        String groupId = newTestGroup("jwt-authz");
        String token = signJwt(TRUSTED_KEY_PAIR, TEST_ISSUER, List.of(TEST_AUDIENCE), "user-7",
                Instant.now().plusSeconds(300));

        mockMvc.perform(get("/v3/api-docs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/swagger-ui/index.html")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());

        doThrow(new GroupAccessDeniedException("Not a member"))
                .when(groupAuthorizationClient).verifyReadPermission(groupId, "user-7");
        mockMvc.perform(get("/api/v1/groups/" + groupId + "/media")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());

        doThrow(new AuthorizationServiceException("Group Service timeout", new SocketTimeoutException("Read timed out")))
                .when(groupAuthorizationClient).verifyReadPermission(groupId, "user-7");
        mockMvc.perform(get("/api/v1/groups/" + groupId + "/media")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isServiceUnavailable());

        doThrow(new AuthorizationServiceException("Group Service unavailable"))
                .when(groupAuthorizationClient).verifyUploadPermission(groupId, "user-7");
        mockMvc.perform(post("/api/v1/groups/" + groupId + "/media/uploads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalFilename\":\"pic.png\",\"contentType\":\"image/png\",\"expectedSizeBytes\":1024}"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void mapsKeycloakRolesClaimIntoSpringAuthoritiesWhilePreservingSubjectAsPrincipalName() throws Exception {
        String groupId = newTestGroup("jwt-roles");
        doNothing().when(groupAuthorizationClient).verifyReadPermission(anyString(), anyString());

        // 1. Member token -> ROLE_circle-member, not ROLE_circle-admin
        String memberToken = signJwtWithRoles(TRUSTED_KEY_PAIR, TEST_ISSUER, List.of(TEST_AUDIENCE),
                "asha-sub-1", Instant.now().plusSeconds(300), List.of("circle-member"));
        mockMvc.perform(get("/api/v1/groups/" + groupId + "/media")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(authenticated().withAuthentication(auth -> {
                    org.assertj.core.api.Assertions.assertThat(auth.getName()).isEqualTo("asha-sub-1");
                    org.assertj.core.api.Assertions.assertThat(auth.getAuthorities())
                            .extracting(GrantedAuthority::getAuthority)
                            .contains("ROLE_circle-member")
                            .doesNotContain("ROLE_circle-admin");
                }));

        // 2. Admin token -> ROLE_circle-admin
        String adminToken = signJwtWithRoles(TRUSTED_KEY_PAIR, TEST_ISSUER, List.of(TEST_AUDIENCE),
                "manager-sub-2", Instant.now().plusSeconds(300), List.of("circle-admin"));
        mockMvc.perform(get("/api/v1/groups/" + groupId + "/media")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(authenticated().withAuthentication(auth -> {
                    org.assertj.core.api.Assertions.assertThat(auth.getName()).isEqualTo("manager-sub-2");
                    org.assertj.core.api.Assertions.assertThat(auth.getAuthorities())
                            .extracting(GrantedAuthority::getAuthority)
                            .contains("ROLE_circle-admin")
                            .doesNotContain("ROLE_circle-member");
                }));

        // 3. Missing roles claim -> no ROLE_* authorities, sub still mapped to getName()
        String noRolesToken = signJwtWithRoles(TRUSTED_KEY_PAIR, TEST_ISSUER, List.of(TEST_AUDIENCE),
                "plain-sub-3", Instant.now().plusSeconds(300), null);
        mockMvc.perform(get("/api/v1/groups/" + groupId + "/media")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + noRolesToken))
                .andExpect(status().isOk())
                .andExpect(authenticated().withAuthentication(auth -> {
                    org.assertj.core.api.Assertions.assertThat(auth.getName()).isEqualTo("plain-sub-3");
                    org.assertj.core.api.Assertions.assertThat(auth.getAuthorities())
                            .extracting(GrantedAuthority::getAuthority)
                            .doesNotContain("ROLE_circle-member", "ROLE_circle-admin")
                            .noneMatch(a -> a.startsWith("ROLE_"));
                }));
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

    private String signJwt(
            KeyPair keyPair,
            String issuer,
            List<String> audience,
            String subject,
            Instant expiresAt
    ) throws Exception {
        return signJwtWithRoles(keyPair, issuer, audience, subject, expiresAt, null);
    }

    private String signJwtWithRoles(
            KeyPair keyPair,
            String issuer,
            List<String> audience,
            String subject,
            Instant expiresAt,
            List<String> roles
    ) throws Exception {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .audience(audience)
                .subject(subject)
                .issueTime(Date.from(Instant.now().minusSeconds(300)))
                .expirationTime(Date.from(expiresAt));
        if (roles != null) {
            builder.claim("roles", roles);
        }
        SignedJWT signedJwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), builder.build());
        signedJwt.sign(new RSASSASigner((RSAPrivateKey) keyPair.getPrivate()));
        return signedJwt.serialize();
    }

    private String newTestGroup(String prefix) {
        String id = prefix + "-" + UUID.randomUUID();
        groupsToCleanup.add(id);
        return id;
    }

    private static org.assertj.core.api.AbstractStringAssert<?> assertThat(String actual) {
        return org.assertj.core.api.Assertions.assertThat(actual);
    }
}
