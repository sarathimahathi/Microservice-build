package com.circleup.expense_service.integration;

import com.circleup.expense.moderation.v1.ApplyExpenseModerationActionRequest;
import com.circleup.expense.moderation.v1.ApplyExpenseModerationActionResponse;
import com.circleup.expense.moderation.v1.ExpenseModerationActionType;
import com.circleup.expense.moderation.v1.ExpenseModerationApiGrpc;
import com.circleup.expense.moderation.v1.ExpenseModerationOutcome;
import com.circleup.expense.moderation.v1.GetExpenseModerationViewRequest;
import com.circleup.expense.moderation.v1.GetExpenseModerationViewResponse;
import com.circleup.expense_service.client.GroupMembershipClient;
import com.circleup.expense_service.dto.CreateExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.entity.Expense;
import com.circleup.expense_service.grpc.ExpenseGrpcAuthInterceptor;
import com.circleup.expense_service.grpc.ExpenseModerationGrpcEndpoint;
import com.circleup.expense_service.repository.ExpenseRepository;
import com.circleup.expense_service.repository.OutboxEventRepository;
import com.circleup.expense_service.service.ExpenseService;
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
import io.grpc.stub.MetadataUtils;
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
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ExpenseModerationGrpcIntegrationTest {

    private static final KeyPair TRUSTED_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair UNTRUSTED_KEY_PAIR = generateRsaKeyPair();
    private static final Path TEMP_PUBLIC_KEY_FILE = writePublicKeyPem(TRUSTED_KEY_PAIR);

    @Autowired
    private ExpenseModerationGrpcEndpoint endpoint;

    @Autowired
    private ExpenseGrpcAuthInterceptor authInterceptor;

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private ExpenseRepository expenseRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private GroupMembershipClient groupMembershipClient;

    private Server server;
    private ManagedChannel channel;

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.public-key-location",
                () -> TEMP_PUBLIC_KEY_FILE.toUri().toString());
        registry.add("circleup.security.jwt.roles-claim", () -> "roles");
        registry.add("circleup.security.jwt.role-prefix", () -> "ROLE_");
    }

    @AfterAll
    static void cleanupKey() throws IOException {
        Files.deleteIfExists(TEMP_PUBLIC_KEY_FILE);
    }

    @BeforeEach
    void startInProcessServer() throws IOException {
        String serverName = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .addService(endpoint)
                .intercept(authInterceptor)
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(serverName)
                .directExecutor()
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (channel != null) {
            channel.shutdownNow();
        }
        if (server != null) {
            server.shutdownNow();
        }
        jdbcTemplate.execute("DELETE FROM outbox_events");
        jdbcTemplate.execute("DELETE FROM idempotency_keys");
        jdbcTemplate.execute("DELETE FROM expense_audit_log");
        jdbcTemplate.execute("DELETE FROM expense_shares");
        jdbcTemplate.execute("DELETE FROM expense_participants");
        jdbcTemplate.execute("DELETE FROM expenses");
    }

    @Test
    void enforcesAuthAndRolesOnGrpcEndpoints() throws Exception {
        UUID expenseId = createTestExpense("grpc-auth-group-" + UUID.randomUUID());

        ExpenseModerationApiGrpc.ExpenseModerationApiBlockingStub anonymousStub =
                ExpenseModerationApiGrpc.newBlockingStub(channel);
        assertThatThrownBy(() -> anonymousStub.getExpenseModerationView(
                GetExpenseModerationViewRequest.newBuilder().setExpenseId(expenseId.toString()).build()))
                .isInstanceOf(StatusRuntimeException.class)
                .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
                .isEqualTo(Status.Code.UNAUTHENTICATED);

        String untrustedToken = signJwt(UNTRUSTED_KEY_PAIR, "mod-1", Instant.now().plusSeconds(300), List.of("MODERATOR"));
        ExpenseModerationApiGrpc.ExpenseModerationApiBlockingStub untrustedStub = stubWithToken(untrustedToken);
        assertThatThrownBy(() -> untrustedStub.getExpenseModerationView(
                GetExpenseModerationViewRequest.newBuilder().setExpenseId(expenseId.toString()).build()))
                .isInstanceOf(StatusRuntimeException.class)
                .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
                .isEqualTo(Status.Code.UNAUTHENTICATED);

        String userToken = signJwt(TRUSTED_KEY_PAIR, "user-1", Instant.now().plusSeconds(300), List.of("USER"));
        ExpenseModerationApiGrpc.ExpenseModerationApiBlockingStub userStub = stubWithToken(userToken);
        assertThatThrownBy(() -> userStub.getExpenseModerationView(
                GetExpenseModerationViewRequest.newBuilder().setExpenseId(expenseId.toString()).build()))
                .isInstanceOf(StatusRuntimeException.class)
                .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
                .isEqualTo(Status.Code.PERMISSION_DENIED);

        String circleAdminToken = signJwt(
                TRUSTED_KEY_PAIR,
                "circle-admin-1",
                Instant.now().plusSeconds(300),
                List.of("circle-member", "circle-admin")
        );
        GetExpenseModerationViewResponse adminView = stubWithToken(circleAdminToken).getExpenseModerationView(
                GetExpenseModerationViewRequest.newBuilder().setExpenseId(expenseId.toString()).build());
        assertThat(adminView.getExpenseId()).isEqualTo(expenseId.toString());
    }

    @Test
    void getViewCancelIdempotentReplayConcurrentAndRejectHardDelete() throws Exception {
        UUID expenseId = createTestExpense("grpc-flow-group-" + UUID.randomUUID());
        UUID secondExpenseId = createTestExpense("grpc-flow-group-" + UUID.randomUUID());
        String modToken = signJwt(TRUSTED_KEY_PAIR, "moderator-grpc-1", Instant.now().plusSeconds(300), List.of("MODERATOR"));
        ExpenseModerationApiGrpc.ExpenseModerationApiBlockingStub modStub = stubWithToken(modToken);

        GetExpenseModerationViewResponse view = modStub.getExpenseModerationView(
                GetExpenseModerationViewRequest.newBuilder().setExpenseId(expenseId.toString()).build());
        assertThat(view.getExpenseId()).isEqualTo(expenseId.toString());
        assertThat(view.getAmountMinor()).isEqualTo(10000L);
        assertThat(view.getEffectiveAmountMinor()).isEqualTo(10000L);
        assertThat(view.getStatus()).isEqualTo("ACTIVE");
        assertThat(view.getParticipantsList()).hasSize(2);

        UUID operationId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();

        // Hard delete is safely forbidden to preserve financial ledger auditability
        assertThatThrownBy(() -> modStub.applyExpenseModerationAction(
                ApplyExpenseModerationActionRequest.newBuilder()
                        .setOperationId(UUID.randomUUID().toString())
                        .setReportId(reportId.toString())
                        .setExpenseId(expenseId.toString())
                        .setActionType(ExpenseModerationActionType.HARD_DELETE_EXPENSE)
                        .setReason("Hard delete attempt")
                        .build()))
                .isInstanceOf(StatusRuntimeException.class)
                .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
                .isIn(Status.Code.PERMISSION_DENIED, Status.Code.FAILED_PRECONDITION, Status.Code.INVALID_ARGUMENT);

        // Soft cancellation succeeds and emits EXPENSE_CANCELLED outbox event
        ApplyExpenseModerationActionResponse cancelled = modStub.applyExpenseModerationAction(
                ApplyExpenseModerationActionRequest.newBuilder()
                        .setOperationId(operationId.toString())
                        .setReportId(reportId.toString())
                        .setExpenseId(expenseId.toString())
                        .setActionType(ExpenseModerationActionType.CANCEL_EXPENSE)
                        .setReason("Fraudulent duplicate claim")
                        .build());
        assertThat(cancelled.getOutcome()).isEqualTo(ExpenseModerationOutcome.CANCELLED);
        assertThat(cancelled.getCurrentStatus()).isEqualTo("CANCELLED");
        assertThat(cancelled.getIdempotentReplay()).isFalse();
        assertThat(cancelled.getOutboxEventType()).isEqualTo("EXPENSE_CANCELLED");

        Expense persisted = expenseRepository.findById(expenseId).orElseThrow();
        assertThat(persisted.getStatus()).isEqualTo("CANCELLED");
        assertThat(outboxEventRepository.findAll().stream()
                .filter(e -> expenseId.equals(e.getAggregateId()))
                .map(e -> e.getEventType()))
                .contains("EXPENSE_CANCELLED");

        // Idempotent replay with same operation_id returns cleanly without duplicate cancellation event
        ApplyExpenseModerationActionResponse replay = modStub.applyExpenseModerationAction(
                ApplyExpenseModerationActionRequest.newBuilder()
                        .setOperationId(operationId.toString())
                        .setReportId(reportId.toString())
                        .setExpenseId(expenseId.toString())
                        .setActionType(ExpenseModerationActionType.CANCEL_EXPENSE)
                        .setReason("Fraudulent duplicate claim")
                        .build());
        assertThat(replay.getIdempotentReplay()).isTrue();
        assertThat(replay.getCurrentStatus()).isEqualTo("CANCELLED");

        // Same operation_id reused on a different expense must be rejected
        assertThatThrownBy(() -> modStub.applyExpenseModerationAction(
                ApplyExpenseModerationActionRequest.newBuilder()
                        .setOperationId(operationId.toString())
                        .setReportId(reportId.toString())
                        .setExpenseId(secondExpenseId.toString())
                        .setActionType(ExpenseModerationActionType.CANCEL_EXPENSE)
                        .setReason("Reuse attempt")
                        .build()))
                .isInstanceOf(StatusRuntimeException.class)
                .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
                .isIn(Status.Code.ALREADY_EXISTS, Status.Code.FAILED_PRECONDITION);

        // Concurrent duplicate gRPC execution of a new operationId on secondExpenseId
        UUID concurrentOpId = UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch ready = new CountDownLatch(4);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Callable<ApplyExpenseModerationActionResponse>> tasks = List.of(
                    concurrentCall(modStub, concurrentOpId, reportId, secondExpenseId, ready, go),
                    concurrentCall(modStub, concurrentOpId, reportId, secondExpenseId, ready, go),
                    concurrentCall(modStub, concurrentOpId, reportId, secondExpenseId, ready, go),
                    concurrentCall(modStub, concurrentOpId, reportId, secondExpenseId, ready, go)
            );
            List<Future<ApplyExpenseModerationActionResponse>> futures = tasks.stream().map(pool::submit).toList();
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            for (Future<ApplyExpenseModerationActionResponse> f : futures) {
                ApplyExpenseModerationActionResponse resp = f.get(10, TimeUnit.SECONDS);
                assertThat(resp.getCurrentStatus()).isEqualTo("CANCELLED");
            }
            long cancelEvents = outboxEventRepository.findAll()
                    .stream()
                    .filter(e -> secondExpenseId.equals(e.getAggregateId()) && "EXPENSE_CANCELLED".equals(e.getEventType()))
                    .count();
            assertThat(cancelEvents).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    private Callable<ApplyExpenseModerationActionResponse> concurrentCall(
            ExpenseModerationApiGrpc.ExpenseModerationApiBlockingStub stub,
            UUID operationId,
            UUID reportId,
            UUID expenseId,
            CountDownLatch ready,
            CountDownLatch go
    ) {
        return () -> {
            ready.countDown();
            go.await(5, TimeUnit.SECONDS);
            return stub.applyExpenseModerationAction(ApplyExpenseModerationActionRequest.newBuilder()
                    .setOperationId(operationId.toString())
                    .setReportId(reportId.toString())
                    .setExpenseId(expenseId.toString())
                    .setActionType(ExpenseModerationActionType.CANCEL_EXPENSE)
                    .setReason("Concurrent moderation cancellation")
                    .build());
        };
    }

    private UUID createTestExpense(String groupId) {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("user-payer", "n/a", "ROLE_USER")
        );
        try {
            CreateExpenseRequest req = new CreateExpenseRequest();
            req.setPayerUserId("user-payer");
            req.setDescription("gRPC moderation test expense");
            req.setAmountMinor(10000L);
            req.setCurrency("INR");
            req.setSplitType("EQUAL");
            ExpenseShareRequest s1 = new ExpenseShareRequest();
            s1.setUserId("user-payer");
            ExpenseShareRequest s2 = new ExpenseShareRequest();
            s2.setUserId("user-member");
            req.setShares(List.of(s1, s2));
            ExpenseResponse created = expenseService.createExpense(groupId, req, UUID.randomUUID().toString());
            return created.getId();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private ExpenseModerationApiGrpc.ExpenseModerationApiBlockingStub stubWithToken(String jwt) {
        Metadata metadata = new Metadata();
        metadata.put(ExpenseGrpcAuthInterceptor.AUTHORIZATION_KEY, "Bearer " + jwt);
        metadata.put(ExpenseGrpcAuthInterceptor.CORRELATION_ID_KEY, "corr-" + UUID.randomUUID());
        return ExpenseModerationApiGrpc.newBlockingStub(channel)
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata));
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
            Path file = Files.createTempFile("expense-grpc-pub-", ".pem");
            Files.writeString(file, pem, StandardCharsets.UTF_8);
            return file;
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String signJwt(KeyPair keyPair, String subject, Instant expiresAt, List<String> roles)
            throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(subject)
                .issueTime(Date.from(Instant.now().minusSeconds(60)))
                .expirationTime(Date.from(expiresAt))
                .claim("roles", roles)
                .build();
        SignedJWT signed = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        signed.sign(new RSASSASigner((RSAPrivateKey) keyPair.getPrivate()));
        return signed.serialize();
    }
}
