package com.circleup.admin_service.grpc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.circleup.admin_service.PostgresTestcontainersConfig;
import com.circleup.admin_service.TestJwtSupportConfig;
import com.circleup.admin_service.TestJwtSupportConfig.TestJwtTokenFactory;
import com.circleup.admin_service.dto.ModerationDecisionRequest;
import com.circleup.admin_service.dto.ModerationDecisionType;
import com.circleup.admin_service.entity.EnforcementExecutionStatus;
import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.ModerationEnforcementExecution;
import com.circleup.admin_service.entity.OutboxEvent;
import com.circleup.admin_service.entity.Report;
import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.ReportPriority;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import com.circleup.admin_service.repository.ModerationEnforcementExecutionRepository;
import com.circleup.admin_service.repository.OutboxEventRepository;
import com.circleup.admin_service.repository.ReportRepository;
import com.circleup.expense.moderation.v1.ApplyExpenseModerationActionRequest;
import com.circleup.expense.moderation.v1.ApplyExpenseModerationActionResponse;
import com.circleup.expense.moderation.v1.ExpenseModerationApiGrpc;
import com.circleup.expense.moderation.v1.ExpenseModerationOutcome;
import com.circleup.expense.moderation.v1.GetExpenseModerationViewRequest;
import com.circleup.expense.moderation.v1.GetExpenseModerationViewResponse;
import com.circleup.media.moderation.v1.ApplyMediaModerationActionRequest;
import com.circleup.media.moderation.v1.ApplyMediaModerationActionResponse;
import com.circleup.media.moderation.v1.GetMediaModerationViewRequest;
import com.circleup.media.moderation.v1.GetMediaModerationViewResponse;
import com.circleup.media.moderation.v1.MediaModerationApiGrpc;
import com.circleup.media.moderation.v1.MediaModerationOutcome;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import({
        PostgresTestcontainersConfig.class,
        TestJwtSupportConfig.class,
        AdminGrpcEnforcementIntegrationTest.InProcessGrpcTargetsConfig.class
})
@TestPropertySource(properties = {
        "circleup.security.jwt.roles-claim=roles",
        "circleup.security.jwt.role-prefix=ROLE_",
        "circleup.grpc.enforcement.enabled=true",
        "circleup.grpc.enforcement.internal-service-secret=test-shared-secret",
        "circleup.grpc.enforcement.expense.max-attempts=3",
        "circleup.grpc.enforcement.expense.retry-backoff-ms=5",
        "circleup.grpc.enforcement.media.max-attempts=3",
        "circleup.grpc.enforcement.media.retry-backoff-ms=5"
})
class AdminGrpcEnforcementIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestJwtTokenFactory tokenFactory;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ReportRepository reportRepository;

    @Autowired
    private ModerationEnforcementExecutionRepository executionRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private InProcessGrpcTargetsConfig.TestGrpcTargetController targetController;

    @BeforeEach
    void resetTargets() {
        cleanTestTables();
        targetController.reset();
    }

    @AfterEach
    void cleanTestTables() {
        jdbcTemplate.execute("DELETE FROM moderation_enforcement_executions");
        jdbcTemplate.execute("DELETE FROM outbox_events");
        jdbcTemplate.execute("DELETE FROM admin_audit_logs");
        jdbcTemplate.execute("DELETE FROM moderation_actions");
        jdbcTemplate.execute("DELETE FROM reports");
    }

    @Test
    void inspectsTargetsAndEnforcesExpenseAndMediaWithoutDuplicateKafkaCommands() throws Exception {
        UUID expenseId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        Report expenseReport = reportRepository.saveAndFlush(new Report(
                "reporter-1", TargetType.EXPENSE, expenseId.toString(), "owner-1",
                ReportCategory.FRAUD, "Duplicate expense fraud", null, ReportPriority.NORMAL));
        Report mediaReport = reportRepository.saveAndFlush(new Report(
                "reporter-2", TargetType.MEDIA, mediaId.toString(), "owner-2",
                ReportCategory.SPAM, "Inappropriate uploaded image", null, ReportPriority.NORMAL));

        String adminToken = tokenFactory.createToken("admin-grpc-1", Map.of("roles", List.of("ADMIN")));

        // 1. Inspect Expense target over gRPC and verify auth/correlation propagation
        mockMvc.perform(get("/api/v1/admin/reports/{reportId}/target-view", expenseReport.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("X-Correlation-Id", "corr-view-exp-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetType").value("EXPENSE"))
                .andExpect(jsonPath("$.sourceService").value("expense-service"))
                .andExpect(jsonPath("$.metadata.description").value("Mocked Expense Title"))
                .andExpect(jsonPath("$.metadata.status").value("ACTIVE"));

        assertThat(targetController.lastAuthHeader.get()).isEqualTo("Bearer " + adminToken);
        assertThat(targetController.lastCorrelationHeader.get()).isEqualTo("corr-view-exp-1");
        assertThat(targetController.lastInternalSecret.get()).isEqualTo("test-shared-secret");

        // 2. Inspect Media target over gRPC
        mockMvc.perform(get("/api/v1/admin/reports/{reportId}/target-view", mediaReport.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetType").value("MEDIA"))
                .andExpect(jsonPath("$.sourceService").value("media-service"))
                .andExpect(jsonPath("$.metadata.originalFilename").value("mock-photo.png"));

        // 3. Approve Expense removal -> gRPC succeeds, execution persisted, NO ADMIN_ENFORCEMENT_REQUESTED outbox row
        ModerationDecisionRequest expenseDecision = new ModerationDecisionRequest(
                ModerationDecisionType.APPROVE,
                "Confirmed fraudulent expense",
                "Verified over gRPC inspection",
                EnforcementInstruction.CONTENT_REMOVAL_REQUESTED,
                null
        );
        mockMvc.perform(post("/api/v1/admin/reports/{reportId}/decisions", expenseReport.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(expenseDecision)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newStatus").value("APPROVED"))
                .andExpect(jsonPath("$.enforcementStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.enforcementOutcome").value("CANCELLED"));

        ModerationEnforcementExecution expenseExec =
                executionRepository.findTopByReportIdOrderByCreatedAtDesc(expenseReport.getId()).orElseThrow();
        assertThat(expenseExec.getStatus()).isEqualTo(EnforcementExecutionStatus.SUCCEEDED);
        assertThat(expenseExec.getTargetOutcome()).isEqualTo("CANCELLED");

        // 4. Approve Media removal -> gRPC succeeds, informational outbox only (no duplicate ADMIN_ENFORCEMENT_REQUESTED)
        ModerationDecisionRequest mediaDecision = new ModerationDecisionRequest(
                ModerationDecisionType.APPROVE,
                "Confirmed spam photo",
                null,
                EnforcementInstruction.CONTENT_REMOVAL_REQUESTED,
                null
        );
        mockMvc.perform(post("/api/v1/admin/reports/{reportId}/decisions", mediaReport.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(mediaDecision)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newStatus").value("APPROVED"))
                .andExpect(jsonPath("$.enforcementStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.enforcementOutcome").value("REMOVED"));

        List<OutboxEvent> mediaOutbox = outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                "REPORT", mediaReport.getId());
        assertThat(mediaOutbox).extracting(OutboxEvent::getEventType)
                .doesNotContain("ADMIN_ENFORCEMENT_REQUESTED")
                .contains("ADMIN_MODERATION_DECISION_RECORDED");
    }

    @Test
    void preservesRetryableStateOnUnavailableAndRecoversOnManualRetryWithSameOperationId() throws Exception {
        UUID mediaId = UUID.randomUUID();
        Report report = reportRepository.saveAndFlush(new Report(
                "reporter-retry-1", TargetType.MEDIA, mediaId.toString(), "owner-retry-1",
                ReportCategory.HARASSMENT, "Abusive image upload", null, ReportPriority.HIGH));
        String modToken = tokenFactory.createToken("moderator-retry-1", Map.of("roles", List.of("MODERATOR")));

        targetController.mediaFailureMode.set(Status.Code.UNAVAILABLE);

        ModerationDecisionRequest decision = new ModerationDecisionRequest(
                ModerationDecisionType.APPROVE,
                "Confirmed harassment photo",
                null,
                EnforcementInstruction.CONTENT_REMOVAL_REQUESTED,
                null
        );

        // Must NOT claim enforcement succeeded; returns 503 and preserves APPROVED decision + FAILED_RETRYABLE state
        mockMvc.perform(post("/api/v1/admin/reports/{reportId}/decisions", report.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + modToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(decision)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ENFORCEMENT_TARGET_UNAVAILABLE"))
                .andExpect(jsonPath("$.details.upstreamErrorCode").value("UNAVAILABLE"));

        assertThat(targetController.mediaApplyCalls.get()).isEqualTo(3);

        Report reloaded = reportRepository.findById(report.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(ReportStatus.APPROVED);

        ModerationEnforcementExecution failedExec =
                executionRepository.findTopByReportIdOrderByCreatedAtDesc(report.getId()).orElseThrow();
        assertThat(failedExec.getStatus()).isEqualTo(EnforcementExecutionStatus.FAILED_RETRYABLE);
        assertThat(failedExec.getAttemptCount()).isEqualTo(3);
        UUID originalOperationId = failedExec.getOperationId();

        // Now Media recovers -> manual retry reuses original operation_id and transitions to SUCCEEDED
        targetController.mediaFailureMode.set(null);
        mockMvc.perform(post("/api/v1/admin/reports/{reportId}/enforcement/retry", report.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + modToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.operationId").value(originalOperationId.toString()))
                .andExpect(jsonPath("$.targetOutcome").value("REMOVED"));

        assertThat(targetController.lastMediaOperationId.get()).isEqualTo(originalOperationId.toString());
    }

    @Test
    void doesNotRetryTerminalGrpcPermissionDeniedError() throws Exception {
        UUID expenseId = UUID.randomUUID();
        Report report = reportRepository.saveAndFlush(new Report(
                "reporter-term-1", TargetType.EXPENSE, expenseId.toString(), "owner-term-1",
                ReportCategory.FRAUD, "Terminal test report", null, ReportPriority.NORMAL));
        String modToken = tokenFactory.createToken("moderator-term-1", Map.of("roles", List.of("MODERATOR")));

        targetController.expenseFailureMode.set(Status.Code.PERMISSION_DENIED);

        ModerationDecisionRequest decision = new ModerationDecisionRequest(
                ModerationDecisionType.APPROVE,
                "Confirmed terminal test",
                null,
                EnforcementInstruction.CONTENT_REMOVAL_REQUESTED,
                null
        );

        mockMvc.perform(post("/api/v1/admin/reports/{reportId}/decisions", report.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + modToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(decision)))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("ENFORCEMENT_EXECUTION_FAILED"))
                .andExpect(jsonPath("$.details.upstreamErrorCode").value("PERMISSION_DENIED"));

        assertThat(targetController.expenseApplyCalls.get()).isEqualTo(1);
        ModerationEnforcementExecution terminalExec =
                executionRepository.findTopByReportIdOrderByCreatedAtDesc(report.getId()).orElseThrow();
        assertThat(terminalExec.getStatus()).isEqualTo(EnforcementExecutionStatus.FAILED_TERMINAL);
        assertThat(terminalExec.getAttemptCount()).isEqualTo(1);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class InProcessGrpcTargetsConfig {

        static class TestGrpcTargetController {
            final AtomicInteger expenseApplyCalls = new AtomicInteger();
            final AtomicInteger mediaApplyCalls = new AtomicInteger();
            final AtomicReference<Status.Code> expenseFailureMode = new AtomicReference<>();
            final AtomicReference<Status.Code> mediaFailureMode = new AtomicReference<>();
            final AtomicReference<String> lastAuthHeader = new AtomicReference<>();
            final AtomicReference<String> lastCorrelationHeader = new AtomicReference<>();
            final AtomicReference<String> lastInternalSecret = new AtomicReference<>();
            final AtomicReference<String> lastMediaOperationId = new AtomicReference<>();

            void reset() {
                expenseApplyCalls.set(0);
                mediaApplyCalls.set(0);
                expenseFailureMode.set(null);
                mediaFailureMode.set(null);
                lastAuthHeader.set(null);
                lastCorrelationHeader.set(null);
                lastInternalSecret.set(null);
                lastMediaOperationId.set(null);
            }
        }

        @Bean
        TestGrpcTargetController testGrpcTargetController() {
            return new TestGrpcTargetController();
        }

        @Bean(destroyMethod = "shutdownNow")
        Server inProcessExpenseServer(TestGrpcTargetController ctrl) throws IOException {
            return InProcessServerBuilder.forName("admin-it-expense")
                    .directExecutor()
                    .addService(new ExpenseModerationApiGrpc.ExpenseModerationApiImplBase() {
                        @Override
                        public void getExpenseModerationView(
                                GetExpenseModerationViewRequest request,
                                StreamObserver<GetExpenseModerationViewResponse> responseObserver
                        ) {
                            responseObserver.onNext(GetExpenseModerationViewResponse.newBuilder()
                                    .setExpenseId(request.getExpenseId())
                                    .setGroupId(UUID.randomUUID().toString())
                                    .setPayerUserId("owner-1")
                                    .setCreatedBy("owner-1")
                                    .setDescription("Mocked Expense Title")
                                    .setAmountMinor(5000L)
                                    .setEffectiveAmountMinor(5000L)
                                    .setCurrency("INR")
                                    .setStatus("ACTIVE")
                                    .setCreatedAt(Instant.now().toString())
                                    .build());
                            responseObserver.onCompleted();
                        }

                        @Override
                        public void applyExpenseModerationAction(
                                ApplyExpenseModerationActionRequest request,
                                StreamObserver<ApplyExpenseModerationActionResponse> responseObserver
                        ) {
                            ctrl.expenseApplyCalls.incrementAndGet();
                            Status.Code fail = ctrl.expenseFailureMode.get();
                            if (fail != null) {
                                responseObserver.onError(Status.fromCode(fail)
                                        .withDescription("Simulated Expense " + fail)
                                        .asRuntimeException());
                                return;
                            }
                            responseObserver.onNext(ApplyExpenseModerationActionResponse.newBuilder()
                                    .setOperationId(request.getOperationId())
                                    .setExpenseId(request.getExpenseId())
                                    .setGroupId(UUID.randomUUID().toString())
                                    .setPreviousStatus("ACTIVE")
                                    .setCurrentStatus("CANCELLED")
                                    .setOutcome(ExpenseModerationOutcome.CANCELLED)
                                    .setIdempotentReplay(false)
                                    .setProcessedAt(Instant.now().toString())
                                    .setOutboxEventType("EXPENSE_CANCELLED")
                                    .build());
                            responseObserver.onCompleted();
                        }
                    })
                    .intercept(metadataCaptureInterceptor(ctrl))
                    .build()
                    .start();
        }

        @Bean(destroyMethod = "shutdownNow")
        Server inProcessMediaServer(TestGrpcTargetController ctrl) throws IOException {
            return InProcessServerBuilder.forName("admin-it-media")
                    .directExecutor()
                    .addService(new MediaModerationApiGrpc.MediaModerationApiImplBase() {
                        @Override
                        public void getMediaModerationView(
                                GetMediaModerationViewRequest request,
                                StreamObserver<GetMediaModerationViewResponse> responseObserver
                        ) {
                            responseObserver.onNext(GetMediaModerationViewResponse.newBuilder()
                                    .setMediaId(request.getMediaId())
                                    .setGroupId(UUID.randomUUID().toString())
                                    .setUploadedBy("owner-2")
                                    .setOriginalFilename("mock-photo.png")
                                    .setContentType("image/png")
                                    .setSizeBytes(68L)
                                    .setStatus("READY")
                                    .setScanStatus("CLEAN")
                                    .build());
                            responseObserver.onCompleted();
                        }

                        @Override
                        public void applyMediaModerationAction(
                                ApplyMediaModerationActionRequest request,
                                StreamObserver<ApplyMediaModerationActionResponse> responseObserver
                        ) {
                            ctrl.mediaApplyCalls.incrementAndGet();
                            ctrl.lastMediaOperationId.set(request.getOperationId());
                            Status.Code fail = ctrl.mediaFailureMode.get();
                            if (fail != null) {
                                responseObserver.onError(Status.fromCode(fail)
                                        .withDescription("Simulated Media " + fail)
                                        .asRuntimeException());
                                return;
                            }
                            responseObserver.onNext(ApplyMediaModerationActionResponse.newBuilder()
                                    .setOperationId(request.getOperationId())
                                    .setMediaId(request.getMediaId())
                                    .setGroupId(UUID.randomUUID().toString())
                                    .setCurrentStatus("MODERATED_REMOVED")
                                    .setOutcome(MediaModerationOutcome.REMOVED)
                                    .setIdempotentReplay(false)
                                    .setStorageCleanupCompleted(true)
                                    .setProcessedAt(Instant.now().toString())
                                    .setOutboxEventType("MEDIA_DELETED")
                                    .build());
                            responseObserver.onCompleted();
                        }
                    })
                    .intercept(metadataCaptureInterceptor(ctrl))
                    .build()
                    .start();
        }

        @Bean(destroyMethod = "shutdownNow")
        ManagedChannel inProcessExpenseChannel(Server inProcessExpenseServer) {
            return InProcessChannelBuilder.forName("admin-it-expense").directExecutor().build();
        }

        @Bean(destroyMethod = "shutdownNow")
        ManagedChannel inProcessMediaChannel(Server inProcessMediaServer) {
            return InProcessChannelBuilder.forName("admin-it-media").directExecutor().build();
        }

        @Bean
        @Primary
        ExpenseModerationGrpcClient primaryTestExpenseGrpcClient(
                AdminGrpcClientProperties properties,
                GrpcClientAuthMetadataInterceptor authMetadataInterceptor,
                ManagedChannel inProcessExpenseChannel
        ) {
            return new ExpenseModerationGrpcClient(properties, authMetadataInterceptor, inProcessExpenseChannel);
        }

        @Bean
        @Primary
        MediaModerationGrpcClient primaryTestMediaGrpcClient(
                AdminGrpcClientProperties properties,
                GrpcClientAuthMetadataInterceptor authMetadataInterceptor,
                ManagedChannel inProcessMediaChannel
        ) {
            return new MediaModerationGrpcClient(properties, authMetadataInterceptor, inProcessMediaChannel);
        }

        private static ServerInterceptor metadataCaptureInterceptor(TestGrpcTargetController ctrl) {
            return new ServerInterceptor() {
                @Override
                public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
                        ServerCall<ReqT, RespT> call,
                        Metadata headers,
                        ServerCallHandler<ReqT, RespT> next
                ) {
                    ctrl.lastAuthHeader.set(headers.get(GrpcClientAuthMetadataInterceptor.AUTHORIZATION_HEADER));
                    ctrl.lastCorrelationHeader.set(headers.get(GrpcClientAuthMetadataInterceptor.CORRELATION_ID_HEADER));
                    ctrl.lastInternalSecret.set(headers.get(GrpcClientAuthMetadataInterceptor.INTERNAL_SERVICE_TOKEN_HEADER));
                    return next.startCall(call, headers);
                }
            };
        }
    }
}
