package com.circleup.media_service.service;

import com.circleup.media.moderation.v1.ApplyMediaModerationActionRequest;
import com.circleup.media.moderation.v1.ApplyMediaModerationActionResponse;
import com.circleup.media.moderation.v1.GetMediaModerationViewRequest;
import com.circleup.media.moderation.v1.GetMediaModerationViewResponse;
import com.circleup.media.moderation.v1.MediaModerationActionType;
import com.circleup.media.moderation.v1.MediaModerationApiGrpc;
import com.circleup.media.moderation.v1.MediaModerationOutcome;
import com.circleup.media_service.dto.CompleteUploadRequest;
import com.circleup.media_service.dto.CreateUploadIntentRequest;
import com.circleup.media_service.dto.UploadIntentResponse;
import com.circleup.media_service.entity.Album;
import com.circleup.media_service.entity.MediaAsset;
import com.circleup.media_service.entity.MediaStatus;
import com.circleup.media_service.grpc.MediaGrpcAuthInterceptor;
import com.circleup.media_service.grpc.MediaModerationGrpcEndpoint;
import com.circleup.media_service.repository.AlbumItemRepository;
import com.circleup.media_service.repository.AlbumRepository;
import com.circleup.media_service.repository.MediaAssetRepository;
import com.circleup.media_service.repository.MediaAuditLogRepository;
import com.circleup.media_service.repository.MediaThumbnailRepository;
import com.circleup.media_service.repository.OutboxEventRepository;
import com.circleup.media_service.repository.ProcessedModerationEventRepository;
import com.circleup.media_service.repository.StorageUsageRepository;
import com.circleup.media_service.repository.UploadSessionRepository;
import com.circleup.media_service.security.GroupAuthorizationClient;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.protobuf.services.ProtoReflectionServiceV1;
import io.grpc.reflection.v1.ServerReflectionGrpc;
import io.grpc.reflection.v1.ServerReflectionRequest;
import io.grpc.reflection.v1.ServerReflectionResponse;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
        "spring.datasource.hikari.maximum-pool-size=5"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MediaModerationGrpcIntegrationTest {

    private static final KeyPair TRUSTED_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair UNTRUSTED_KEY_PAIR = generateRsaKeyPair();
    private static final Path TEMP_PUBLIC_KEY_FILE = writePublicKeyPem(TRUSTED_KEY_PAIR);

    @Autowired
    private MediaModerationGrpcEndpoint endpoint;

    @Autowired
    private MediaGrpcAuthInterceptor authInterceptor;

    @Autowired
    private UploadSessionService uploadSessionService;

    @Autowired
    private UploadCompletionService uploadCompletionService;

    @Autowired
    private MediaProcessingWorker processingWorker;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private MediaThumbnailRepository mediaThumbnailRepository;

    @Autowired
    private AlbumRepository albumRepository;

    @Autowired
    private AlbumItemRepository albumItemRepository;

    @Autowired
    private StorageUsageRepository storageUsageRepository;

    @Autowired
    private UploadSessionRepository uploadSessionRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private MediaAuditLogRepository mediaAuditLogRepository;

    @Autowired
    private ProcessedModerationEventRepository processedModerationEventRepository;

    @MockitoBean
    private GroupAuthorizationClient groupAuthorizationClient;

    @MockitoBean
    private MinioStorageService minioStorageService;

    @MockitoBean
    private ClamAvScanService clamAvScanService;

    private final List<String> groupsToCleanup = new ArrayList<>();
    private Server server;
    private ManagedChannel channel;

    @DynamicPropertySource
    static void registerJwtKey(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.public-key-location",
                () -> TEMP_PUBLIC_KEY_FILE.toUri().toString());
        registry.add("media.security.jwt.roles-claim", () -> "roles");
        registry.add("media.security.jwt.role-prefix", () -> "ROLE_");
    }

    @AfterAll
    static void cleanupKey() throws IOException {
        Files.deleteIfExists(TEMP_PUBLIC_KEY_FILE);
    }

    @BeforeEach
    void startServer() throws IOException {
        String serverName = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .addService(endpoint)
                .addService(ProtoReflectionServiceV1.newInstance())
                .intercept(authInterceptor)
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(serverName)
                .directExecutor()
                .build();
    }

    @AfterEach
    void cleanup() {
        if (channel != null) {
            channel.shutdownNow();
        }
        if (server != null) {
            server.shutdownNow();
        }
        Mockito.reset(groupAuthorizationClient, minioStorageService, clamAvScanService);
        for (String groupId : groupsToCleanup) {
            mediaAuditLogRepository.deleteAll(mediaAuditLogRepository.findByGroupIdOrderByCreatedAtDesc(groupId));
            List<Album> albums = albumRepository.findByGroupIdOrderByCreatedAtDesc(groupId);
            for (Album album : albums) {
                album.setCoverMedia(null);
            }
            albumRepository.saveAllAndFlush(albums);
            for (Album album : albums) {
                albumItemRepository.deleteAll(
                        albumItemRepository.findByAlbumIdOrderBySortOrderAscCreatedAtAsc(album.getId()));
            }
            albumRepository.deleteAll(albums);

            List<MediaAsset> assets = new ArrayList<>();
            for (MediaStatus status : MediaStatus.values()) {
                assets.addAll(mediaAssetRepository.findByGroupIdAndStatusOrderByCreatedAtDesc(groupId, status));
            }
            for (MediaAsset asset : assets) {
                processedModerationEventRepository.deleteAll(
                        processedModerationEventRepository.findByMediaAssetIdOrderByProcessedAtDesc(asset.getId()));
                outboxEventRepository.deleteAll(
                        outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                                UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, asset.getId()));
                mediaThumbnailRepository.deleteAll(mediaThumbnailRepository.findByMediaAssetId(asset.getId()));
                uploadSessionRepository.deleteAll(
                        uploadSessionRepository.findByMediaAssetIdOrderByCreatedAtDesc(asset.getId()));
            }
            mediaAssetRepository.deleteAll(assets);
            storageUsageRepository.findByGroupId(groupId).ifPresent(storageUsageRepository::delete);
        }
        groupsToCleanup.clear();
    }

    @Test
    void enforcesAuthRolesAndValidationOnMediaGrpc() throws Exception {
        String groupId = newTestGroup("it-grpc-auth");
        MediaAsset readyAsset = createReadyAsset(groupId, "uploader-1", createPng(160, 120));

        MediaModerationApiGrpc.MediaModerationApiBlockingStub anonymousStub =
                MediaModerationApiGrpc.newBlockingStub(channel);
        assertThatThrownBy(() -> anonymousStub.getMediaModerationView(
                GetMediaModerationViewRequest.newBuilder().setMediaId(readyAsset.getId().toString()).build()))
                .isInstanceOf(StatusRuntimeException.class)
                .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
                .isEqualTo(Status.Code.UNAUTHENTICATED);

        String untrustedToken = signJwt(UNTRUSTED_KEY_PAIR, "mod-1", List.of("MODERATOR"));
        assertThatThrownBy(() -> stubWithToken(untrustedToken).getMediaModerationView(
                GetMediaModerationViewRequest.newBuilder().setMediaId(readyAsset.getId().toString()).build()))
                .isInstanceOf(StatusRuntimeException.class)
                .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
                .isEqualTo(Status.Code.UNAUTHENTICATED);

        String userToken = signJwt(TRUSTED_KEY_PAIR, "user-1", List.of("USER"));
        assertThatThrownBy(() -> stubWithToken(userToken).applyMediaModerationAction(
                ApplyMediaModerationActionRequest.newBuilder()
                        .setOperationId(UUID.randomUUID().toString())
                        .setReportId(UUID.randomUUID().toString())
                        .setMediaId(readyAsset.getId().toString())
                        .setActionType(MediaModerationActionType.REMOVE_MEDIA)
                        .setReason("Not authorized")
                        .build()))
                .isInstanceOf(StatusRuntimeException.class)
                .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
                .isEqualTo(Status.Code.PERMISSION_DENIED);

        String modToken = signJwt(TRUSTED_KEY_PAIR, "mod-1", List.of("MODERATOR"));
        MediaModerationApiGrpc.MediaModerationApiBlockingStub modStub = stubWithToken(modToken);

        assertThatThrownBy(() -> modStub.getMediaModerationView(
                GetMediaModerationViewRequest.newBuilder().setMediaId("not-a-uuid").build()))
                .isInstanceOf(StatusRuntimeException.class)
                .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
                .isEqualTo(Status.Code.INVALID_ARGUMENT);

        assertThatThrownBy(() -> modStub.getMediaModerationView(
                GetMediaModerationViewRequest.newBuilder().setMediaId(UUID.randomUUID().toString()).build()))
                .isInstanceOf(StatusRuntimeException.class)
                .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
                .isEqualTo(Status.Code.NOT_FOUND);

        String circleAdminToken = signJwt(TRUSTED_KEY_PAIR, "circle-admin-1", List.of("circle-member", "circle-admin"));
        GetMediaModerationViewResponse circleAdminView = stubWithToken(circleAdminToken).getMediaModerationView(
                GetMediaModerationViewRequest.newBuilder().setMediaId(readyAsset.getId().toString()).build());
        assertThat(circleAdminView.getMediaId()).isEqualTo(readyAsset.getId().toString());
    }

    @Test
    void inspectsMetadataRemovesMediaOnceAndReplaysIdempotently() throws Exception {
        String groupId = newTestGroup("it-grpc-remove");
        MediaAsset readyAsset = createReadyAsset(groupId, "uploader-2", createPng(240, 180));
        MediaAsset otherAsset = createReadyAsset(groupId, "uploader-2", createPng(200, 150));

        String modToken = signJwt(TRUSTED_KEY_PAIR, "moderator-media-1", List.of("ADMIN"));
        MediaModerationApiGrpc.MediaModerationApiBlockingStub modStub = stubWithToken(modToken);

        GetMediaModerationViewResponse view = modStub.getMediaModerationView(
                GetMediaModerationViewRequest.newBuilder().setMediaId(readyAsset.getId().toString()).build());
        assertThat(view.getMediaId()).isEqualTo(readyAsset.getId().toString());
        assertThat(view.getGroupId()).isEqualTo(groupId);
        assertThat(view.getStatus()).isEqualTo("READY");
        assertThat(view.getScanStatus()).isEqualTo("CLEAN");
        assertThat(view.getOriginalFilename()).isEqualTo("photo.png");

        UUID operationId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        doNothing().when(minioStorageService).deleteObject(any());

        ApplyMediaModerationActionResponse removal = modStub.applyMediaModerationAction(
                ApplyMediaModerationActionRequest.newBuilder()
                        .setOperationId(operationId.toString())
                        .setReportId(reportId.toString())
                        .setMediaId(readyAsset.getId().toString())
                        .setActionType(MediaModerationActionType.REMOVE_MEDIA)
                        .setReason("Moderation takedown over gRPC")
                        .build());

        assertThat(removal.getOutcome()).isEqualTo(MediaModerationOutcome.REMOVED);
        assertThat(removal.getCurrentStatus()).isEqualTo("MODERATED_REMOVED");
        assertThat(removal.getIdempotentReplay()).isFalse();
        assertThat(removal.getStorageCleanupCompleted()).isTrue();
        assertThat(removal.getOutboxEventType()).isEqualTo("MEDIA_DELETED");

        verify(minioStorageService, atLeastOnce()).deleteObject(readyAsset.getObjectKey());
        assertThat(mediaAssetRepository.findById(readyAsset.getId()).orElseThrow().getStatus())
                .isEqualTo(MediaStatus.MODERATED_REMOVED);
        assertThat(outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                UploadCompletionService.AGGREGATE_TYPE_MEDIA_ASSET, readyAsset.getId()))
                .extracting(e -> e.getEventType())
                .contains("MEDIA_DELETED");

        // Duplicate operation_id returns idempotent replay cleanly
        ApplyMediaModerationActionResponse replay = modStub.applyMediaModerationAction(
                ApplyMediaModerationActionRequest.newBuilder()
                        .setOperationId(operationId.toString())
                        .setReportId(reportId.toString())
                        .setMediaId(readyAsset.getId().toString())
                        .setActionType(MediaModerationActionType.REMOVE_MEDIA)
                        .setReason("Moderation takedown over gRPC")
                        .build());
        assertThat(replay.getIdempotentReplay()).isTrue();
        assertThat(replay.getOutcome()).isEqualTo(MediaModerationOutcome.REMOVED);

        // Same operation_id reused on a different asset must fail safely
        assertThatThrownBy(() -> modStub.applyMediaModerationAction(
                ApplyMediaModerationActionRequest.newBuilder()
                        .setOperationId(operationId.toString())
                        .setReportId(reportId.toString())
                        .setMediaId(otherAsset.getId().toString())
                        .setActionType(MediaModerationActionType.REMOVE_MEDIA)
                        .setReason("Conflicting operation reuse")
                        .build()))
                .isInstanceOf(StatusRuntimeException.class)
                .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
                .isIn(Status.Code.FAILED_PRECONDITION, Status.Code.ALREADY_EXISTS);
    }

    @Test
    void reportsFalseStorageCleanupCompletedWhenPostCommitMinioDeletionFails() throws Exception {
        String groupId = newTestGroup("it-grpc-cleanup-fail");
        MediaAsset readyAsset = createReadyAsset(groupId, "uploader-fail-1", createPng(180, 120));

        String adminToken = signJwt(TRUSTED_KEY_PAIR, "admin-cleanup-1", List.of("ADMIN"));
        MediaModerationApiGrpc.MediaModerationApiBlockingStub adminStub = stubWithToken(adminToken);

        UUID operationId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        doThrow(new RuntimeException("Simulated MinIO outage")).when(minioStorageService).deleteObject(any());

        ApplyMediaModerationActionResponse removal = adminStub.applyMediaModerationAction(
                ApplyMediaModerationActionRequest.newBuilder()
                        .setOperationId(operationId.toString())
                        .setReportId(reportId.toString())
                        .setMediaId(readyAsset.getId().toString())
                        .setActionType(MediaModerationActionType.REMOVE_MEDIA)
                        .setReason("Takedown with simulated MinIO failure")
                        .build());

        assertThat(removal.getOutcome()).isEqualTo(MediaModerationOutcome.REMOVED);
        assertThat(removal.getCurrentStatus()).isEqualTo("MODERATED_REMOVED");
        assertThat(removal.getStorageCleanupCompleted()).isFalse();

        ApplyMediaModerationActionResponse replay = adminStub.applyMediaModerationAction(
                ApplyMediaModerationActionRequest.newBuilder()
                        .setOperationId(operationId.toString())
                        .setReportId(reportId.toString())
                        .setMediaId(readyAsset.getId().toString())
                        .setActionType(MediaModerationActionType.REMOVE_MEDIA)
                        .setReason("Takedown with simulated MinIO failure")
                        .build());

        assertThat(replay.getIdempotentReplay()).isTrue();
        assertThat(replay.getStorageCleanupCompleted()).isFalse();
    }

    @Test
    void protectsGrpcReflectionFailClosedAcrossAnonymousUserAndModerator() throws Exception {
        // 1. Anonymous reflection call must fail UNAUTHENTICATED
        assertThatThrownBy(() -> invokeListServicesReflection(ServerReflectionGrpc.newStub(channel)))
                .isInstanceOf(StatusRuntimeException.class)
                .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
                .isEqualTo(Status.Code.UNAUTHENTICATED);

        // 2. Non-privileged USER role must fail PERMISSION_DENIED
        String userToken = signJwt(TRUSTED_KEY_PAIR, "user-refl-1", List.of("USER"));
        assertThatThrownBy(() -> invokeListServicesReflection(reflectionStubWithToken(userToken)))
                .isInstanceOf(StatusRuntimeException.class)
                .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
                .isEqualTo(Status.Code.PERMISSION_DENIED);

        // 3. Privileged MODERATOR role may query reflection
        String modToken = signJwt(TRUSTED_KEY_PAIR, "mod-refl-1", List.of("MODERATOR"));
        ServerReflectionResponse response = invokeListServicesReflection(reflectionStubWithToken(modToken));
        assertThat(response.getListServicesResponse().getServiceList())
                .extracting(s -> s.getName())
                .contains("circleup.media.moderation.v1.MediaModerationApi");
    }

    private ServerReflectionGrpc.ServerReflectionStub reflectionStubWithToken(String jwt) {
        Metadata metadata = new Metadata();
        metadata.put(MediaGrpcAuthInterceptor.AUTHORIZATION_HEADER, "Bearer " + jwt);
        metadata.put(MediaGrpcAuthInterceptor.CORRELATION_ID_HEADER, "corr-" + UUID.randomUUID());
        return ServerReflectionGrpc.newStub(channel)
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata));
    }

    private static ServerReflectionResponse invokeListServicesReflection(
            ServerReflectionGrpc.ServerReflectionStub stub
    ) throws Exception {
        CompletableFuture<ServerReflectionResponse> future = new CompletableFuture<>();
        AtomicReference<StreamObserver<ServerReflectionRequest>> reqRef = new AtomicReference<>();
        StreamObserver<ServerReflectionRequest> requestObserver = stub.serverReflectionInfo(
                new StreamObserver<>() {
                    @Override
                    public void onNext(ServerReflectionResponse value) {
                        future.complete(value);
                    }

                    @Override
                    public void onError(Throwable t) {
                        future.completeExceptionally(t);
                    }

                    @Override
                    public void onCompleted() {
                        if (!future.isDone()) {
                            future.completeExceptionally(new IllegalStateException("Reflection stream completed empty"));
                        }
                    }
                });
        reqRef.set(requestObserver);
        requestObserver.onNext(ServerReflectionRequest.newBuilder().setListServices("").build());
        requestObserver.onCompleted();
        try {
            return future.get(5, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException ex) {
            if (ex.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw ex;
        }
    }

    private String newTestGroup(String prefix) {
        String groupId = prefix + "-" + UUID.randomUUID();
        groupsToCleanup.add(groupId);
        return groupId;
    }

    private MediaAsset createReadyAsset(String groupId, String owner, byte[] pngBytes) {
        doNothing().when(groupAuthorizationClient).verifyUploadPermission(groupId, owner);
        when(minioStorageService.getBucketName()).thenReturn("circleup-media");
        when(minioStorageService.generateOpaqueObjectKey("groups/" + groupId + "/originals"))
                .thenAnswer(inv -> "groups/" + groupId + "/originals/" + UUID.randomUUID());
        when(minioStorageService.generatePresignedPostUpload(any(), eq("image/png"), anyLong(), anyLong(), any()))
                .thenReturn(new MinioStorageService.PresignedPostUpload(
                        "http://localhost:9000/circleup-media", Map.of("key", "opaque")));

        UploadIntentResponse intent = uploadSessionService.createUploadIntent(
                groupId, owner, new CreateUploadIntentRequest("photo.png", "image/png", (long) pngBytes.length, "Caption"));
        MediaAsset asset = mediaAssetRepository.findById(intent.mediaAssetId()).orElseThrow();
        when(minioStorageService.statObject(asset.getObjectKey()))
                .thenReturn(new MinioStorageService.StoredObjectMetadata(pngBytes.length, "image/png", "etag-grpc", null));
        uploadCompletionService.completeUpload(intent.mediaAssetId(), owner, new CompleteUploadRequest(intent.uploadSessionId()));

        when(minioStorageService.downloadObject(asset.getObjectKey()))
                .thenReturn(new ByteArrayInputStream(pngBytes));
        when(clamAvScanService.scan(any(InputStream.class)))
                .thenReturn(ClamAvScanResult.clean(pngBytes.length));
        when(minioStorageService.generateOpaqueObjectKey(eq("groups/" + groupId + "/thumbnails/" + asset.getId())))
                .thenAnswer(inv -> "groups/" + groupId + "/thumbnails/" + asset.getId() + "/" + UUID.randomUUID());
        doNothing().when(minioStorageService).uploadObject(any(), any(), anyLong(), any());

        assertThat(processingWorker.processPendingBatch()).isGreaterThanOrEqualTo(1);
        return mediaAssetRepository.findById(asset.getId()).orElseThrow();
    }

    private MediaModerationApiGrpc.MediaModerationApiBlockingStub stubWithToken(String jwt) {
        Metadata metadata = new Metadata();
        metadata.put(MediaGrpcAuthInterceptor.AUTHORIZATION_HEADER, "Bearer " + jwt);
        metadata.put(MediaGrpcAuthInterceptor.CORRELATION_ID_HEADER, "corr-" + UUID.randomUUID());
        return MediaModerationApiGrpc.newBlockingStub(channel)
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata));
    }

    private static byte[] createPng(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.GREEN);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(image, "png", baos);
        return baos.toByteArray();
    }

    private static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Path writePublicKeyPem(KeyPair keyPair) {
        try {
            String base64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                    .encodeToString(keyPair.getPublic().getEncoded());
            String pem = "-----BEGIN PUBLIC KEY-----\n" + base64 + "\n-----END PUBLIC KEY-----\n";
            Path file = Files.createTempFile("media-grpc-pub-", ".pem");
            Files.writeString(file, pem, StandardCharsets.UTF_8);
            return file;
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String signJwt(KeyPair keyPair, String subject, List<String> roles) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(subject)
                .issueTime(Date.from(Instant.now().minusSeconds(60)))
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("roles", roles)
                .build();
        SignedJWT signed = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        signed.sign(new RSASSASigner((RSAPrivateKey) keyPair.getPrivate()));
        return signed.serialize();
    }
}
