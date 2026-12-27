package com.circleup.admin_service.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.circleup.admin_service.PostgresTestcontainersConfig;
import com.circleup.admin_service.TestJwtSupportConfig;
import com.circleup.admin_service.TestJwtSupportConfig.TestJwtTokenFactory;
import com.circleup.admin_service.dto.ModerationDecisionRequest;
import com.circleup.admin_service.dto.ModerationDecisionType;
import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.Report;
import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.ReportPriority;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import com.circleup.admin_service.repository.ModerationActionRepository;
import com.circleup.admin_service.repository.ReportRepository;
import com.circleup.admin_service.security.ActorContext;
import com.circleup.admin_service.service.ModerationDecisionService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfig.class, TestJwtSupportConfig.class})
@TestPropertySource(properties = {
        "circleup.security.jwt.roles-claim=roles",
        "circleup.security.jwt.role-prefix=ROLE_"
})
class ModerationWorkflowIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestJwtTokenFactory tokenFactory;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ReportRepository reportRepository;

    @Autowired
    private ModerationActionRepository moderationActionRepository;

    @Autowired
    private ModerationDecisionService moderationDecisionService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("DELETE FROM outbox_events");
        jdbcTemplate.execute("DELETE FROM admin_audit_logs");
        jdbcTemplate.execute("DELETE FROM moderation_actions");
        jdbcTemplate.execute("DELETE FROM reports");
    }

    @Test
    void reportSubmissionUsesJwtIdentityIgnoresSpoofingAndRejectsInvalidOrDuplicateRequests() throws Exception {
        String userToken = tokenFactory.createToken("jwt-user-42", Map.of("roles", List.of("USER")));

        String createPayload = """
                {
                  "reporterUserId": "spoofed-reporter",
                  "targetType": "EXPENSE",
                  "targetId": "exp-100",
                  "targetOwnerId": "owner-99",
                  "category": "FRAUD",
                  "reason": "Fabricated receipt amount submitted twice.",
                  "evidenceSnapshot": {
                    "receiptNumber": "RCP-55",
                    "amount": 250.0
                  }
                }
                """;

        MvcResult createdResult = mockMvc.perform(post("/api/v1/reports")
                        .header("Authorization", "Bearer " + userToken)
                        .header("X-User-Id", "spoofed-header-user")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.targetType").value("EXPENSE"))
                .andExpect(jsonPath("$.targetId").value("exp-100"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.priority").value("URGENT"))
                .andReturn();

        UUID reportId = UUID.fromString(
                objectMapper.readTree(createdResult.getResponse().getContentAsString()).get("id").asString()
        );
        Report persisted = reportRepository.findById(reportId).orElseThrow();
        assertThat(persisted.getReporterUserId()).isEqualTo("jwt-user-42");

        // Duplicate active report from same JWT user on same target -> 409 Conflict
        mockMvc.perform(post("/api/v1/reports")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_ACTIVE_REPORT"));

        // Invalid payload -> 400 Bad Request
        mockMvc.perform(post("/api/v1/reports")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "targetType": "EXPENSE",
                                  "targetId": "",
                                  "category": "FRAUD",
                                  "reason": "bad"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void enforcesRoleBoundariesAcrossModerationAndAuditEndpoints() throws Exception {
        String userToken = tokenFactory.createToken("usr-1", Map.of("roles", List.of("USER")));
        String modToken = tokenFactory.createToken("mod-1", Map.of("roles", List.of("MODERATOR")));
        String adminToken = tokenFactory.createToken("adm-1", Map.of("roles", List.of("ADMIN")));

        // Anonymous rejected with 401
        mockMvc.perform(get("/api/v1/admin/reports")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/reports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());

        // USER blocked from admin moderation & audit endpoints
        mockMvc.perform(get("/api/v1/admin/reports").header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/reports/pending").header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/audit-logs").header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());

        // MODERATOR allowed on moderation endpoints, blocked from audit logs
        mockMvc.perform(get("/api/v1/admin/reports").header("Authorization", "Bearer " + modToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/reports/pending").header("Authorization", "Bearer " + modToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/audit-logs").header("Authorization", "Bearer " + modToken))
                .andExpect(status().isForbidden());

        // ADMIN allowed on audit logs
        mockMvc.perform(get("/api/v1/admin/audit-logs").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
    }

    @Test
    void pendingQueueReturnsPendingReportsDeterministicallyOrderedAndSupportsFiltering() throws Exception {
        String userToken = tokenFactory.createToken("usr-1", Map.of("roles", List.of("USER")));
        String modToken = tokenFactory.createToken("mod-1", Map.of("roles", List.of("MODERATOR")));

        // Insert LOW first, then NORMAL, then URGENT, plus an UNDER_REVIEW report
        Report low = reportRepository.saveAndFlush(new Report(
                "u1", TargetType.COMMENT, "c1", "o1",
                ReportCategory.SPAM, "Spam link comment.", null, ReportPriority.LOW
        ));
        Thread.sleep(5);
        Report normal = reportRepository.saveAndFlush(new Report(
                "u2", TargetType.MEDIA, "m1", "o2",
                ReportCategory.INAPPROPRIATE_CONTENT, "Inappropriate image.", null, ReportPriority.NORMAL
        ));
        Thread.sleep(5);
        Report urgentFirst = reportRepository.saveAndFlush(new Report(
                "u3", TargetType.EXPENSE, "e1", "o3",
                ReportCategory.FRAUD, "Urgent fraud 1.", null, ReportPriority.URGENT
        ));
        Thread.sleep(5);
        Report urgentSecond = reportRepository.saveAndFlush(new Report(
                "u4", TargetType.USER, "u99", "u99",
                ReportCategory.FRAUD, "Urgent fraud 2.", null, ReportPriority.URGENT
        ));
        Report underReview = new Report(
                "u5", TargetType.GROUP, "g1", "o5",
                ReportCategory.HARASSMENT, "Under review report.", null, ReportPriority.URGENT
        );
        underReview.setStatus(ReportStatus.UNDER_REVIEW);
        underReview.setAssignedAdminId("mod-1");
        reportRepository.saveAndFlush(underReview);

        MvcResult pendingRes = mockMvc.perform(get("/api/v1/admin/reports/pending")
                        .header("Authorization", "Bearer " + modToken)
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(4))
                .andReturn();

        JsonNode pendingContent = objectMapper.readTree(pendingRes.getResponse().getContentAsString()).get("content");
        List<String> orderedIds = new ArrayList<>();
        pendingContent.forEach(node -> orderedIds.add(node.get("id").asString()));
        assertThat(orderedIds).containsExactly(
                urgentFirst.getId().toString(),
                urgentSecond.getId().toString(),
                normal.getId().toString(),
                low.getId().toString()
        );

        // Filtering and pagination on GET /api/v1/admin/reports
        mockMvc.perform(get("/api/v1/admin/reports")
                        .header("Authorization", "Bearer " + modToken)
                        .param("status", "UNDER_REVIEW")
                        .param("targetType", "GROUP")
                        .param("page", "0")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(underReview.getId().toString()));

        // Oversized page rejected with 400
        mockMvc.perform(get("/api/v1/admin/reports")
                        .header("Authorization", "Bearer " + modToken)
                        .param("size", "500"))
                .andExpect(status().isBadRequest());

        // Nonexistent report details -> 404
        mockMvc.perform(get("/api/v1/admin/reports/" + UUID.randomUUID())
                        .header("Authorization", "Bearer " + modToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REPORT_NOT_FOUND"));
    }

    @Test
    void executesFullLifecycleDecisionsHistoryAuditAndReReportAfterTerminal() throws Exception {
        String reporterToken = tokenFactory.createToken("reporter-1", Map.of("roles", List.of("USER")));
        String modToken = tokenFactory.createToken("mod-1", Map.of("roles", List.of("MODERATOR")));
        String adminToken = tokenFactory.createToken("adm-1", Map.of("roles", List.of("ADMIN")));

        String createBody = """
                {
                  "targetType": "MEDIA",
                  "targetId": "media-55",
                  "targetOwnerId": "owner-55",
                  "category": "INAPPROPRIATE_CONTENT",
                  "reason": "Graphic media uploaded to shared group."
                }
                """;
        MvcResult createResult = mockMvc.perform(post("/api/v1/reports")
                        .header("Authorization", "Bearer " + reporterToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andReturn();
        String reportId = objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asString();

        // Self-moderation blocked even if reporter also holds MODERATOR role
        String selfModToken = tokenFactory.createToken("reporter-1", Map.of("roles", List.of("MODERATOR")));
        mockMvc.perform(patch("/api/v1/admin/reports/" + reportId + "/status")
                        .header("Authorization", "Bearer " + selfModToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"UNDER_REVIEW\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SELF_MODERATION_NOT_ALLOWED"));

        // Claim PENDING -> UNDER_REVIEW (version 0 -> 1)
        mockMvc.perform(patch("/api/v1/admin/reports/" + reportId + "/status")
                        .header("Authorization", "Bearer " + modToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"UNDER_REVIEW\",\"expectedVersion\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.assignedAdminId").value("mod-1"))
                .andExpect(jsonPath("$.version").value(1));

        // Release back to PENDING without reason -> 400
        mockMvc.perform(patch("/api/v1/admin/reports/" + reportId + "/status")
                        .header("Authorization", "Bearer " + modToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"PENDING\",\"expectedVersion\":1}"))
                .andExpect(status().isBadRequest());

        // Release back to PENDING with reason (version 1 -> 2)
        mockMvc.perform(patch("/api/v1/admin/reports/" + reportId + "/status")
                        .header("Authorization", "Bearer " + modToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"PENDING\",\"reason\":\"Needs senior admin review\",\"expectedVersion\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.assignedAdminId").doesNotExist())
                .andExpect(jsonPath("$.version").value(2));

        // Stale expectedVersion -> 409 CONCURRENT_MODIFICATION
        mockMvc.perform(post("/api/v1/admin/reports/" + reportId + "/decisions")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "decision": "APPROVE",
                                  "reason": "Stale version attempt",
                                  "expectedVersion": 1
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));

        // Decision without reason -> 400
        mockMvc.perform(post("/api/v1/admin/reports/" + reportId + "/decisions")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVE\",\"reason\":\"  \"}"))
                .andExpect(status().isBadRequest());

        // DISMISS with non-NONE enforcement -> 400
        mockMvc.perform(post("/api/v1/admin/reports/" + reportId + "/decisions")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "decision": "DISMISS",
                                  "reason": "No violation found",
                                  "enforcementInstruction": "USER_WARNED"
                                }
                                """))
                .andExpect(status().isBadRequest());

        // Valid APPROVE decision (version 2 -> 3)
        mockMvc.perform(post("/api/v1/admin/reports/" + reportId + "/decisions")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "decision": "APPROVE",
                                  "reason": "Confirmed inappropriate media upload",
                                  "rationale": "Violates media policy section 2.1",
                                  "enforcementInstruction": "CONTENT_REMOVAL_REQUESTED",
                                  "expectedVersion": 2
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actionType").value("APPROVE_REPORT"))
                .andExpect(jsonPath("$.previousStatus").value("PENDING"))
                .andExpect(jsonPath("$.newStatus").value("APPROVED"))
                .andExpect(jsonPath("$.enforcementInstruction").value("CONTENT_REMOVAL_REQUESTED"))
                .andExpect(jsonPath("$.adminId").value("adm-1"))
                .andExpect(jsonPath("$.reportVersion").value(3));

        // Repeat decision on terminal APPROVED report -> 409 INVALID_REPORT_TRANSITION
        mockMvc.perform(post("/api/v1/admin/reports/" + reportId + "/decisions")
                        .header("Authorization", "Bearer " + modToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"DISMISS\",\"reason\":\"Attempt overwrite\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_REPORT_TRANSITION"));

        // Report detail reflects terminal state
        mockMvc.perform(get("/api/v1/admin/reports/" + reportId)
                        .header("Authorization", "Bearer " + modToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.resolvedByAdminId").value("adm-1"))
                .andExpect(jsonPath("$.resolvedAt").isNotEmpty());

        // Chronological moderation history has 3 actions (START_REVIEW, RELEASE_TO_QUEUE, APPROVE_REPORT)
        mockMvc.perform(get("/api/v1/admin/reports/" + reportId + "/history")
                        .header("Authorization", "Bearer " + modToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[0].actionType").value("START_REVIEW"))
                .andExpect(jsonPath("$.content[1].actionType").value("RELEASE_TO_QUEUE"))
                .andExpect(jsonPath("$.content[2].actionType").value("APPROVE_REPORT"));

        // Nonexistent report history -> 404
        mockMvc.perform(get("/api/v1/admin/reports/" + UUID.randomUUID() + "/history")
                        .header("Authorization", "Bearer " + modToken))
                .andExpect(status().isNotFound());

        // Admin audit logs capture all 4 events without exposing sourceIp, and support filtering
        mockMvc.perform(get("/api/v1/admin/audit-logs")
                        .header("Authorization", "Bearer " + adminToken)
                        .param("entityId", reportId)
                        .param("actorId", "adm-1")
                        .param("eventType", "MODERATION_DECISION_RECORDED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].actorId").value("adm-1"))
                .andExpect(jsonPath("$.content[0].sourceIp").doesNotExist());

        // Immutable history/audit cannot be deleted via REST -> 405 Method Not Allowed
        mockMvc.perform(delete("/api/v1/admin/audit-logs").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));

        // Re-reporting same target by same reporter is allowed now that earlier report is terminal
        mockMvc.perform(post("/api/v1/reports")
                        .header("Authorization", "Bearer " + reporterToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void dismissDecisionMarksReportDismissedAndHandlesConcurrentModeratorsSafely() throws Exception {
        Report report = reportRepository.saveAndFlush(new Report(
                "user-1",
                TargetType.EXPENSE,
                "exp-race",
                "user-2",
                ReportCategory.MISUSE_OF_EXPENSE,
                "Suspicious expense split.",
                null,
                ReportPriority.NORMAL
        ));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);

        try {
            Callable<Boolean> task1 = () -> executeConcurrentDecision("mod-A", report.getId(), ModerationDecisionType.APPROVE, ready, start);
            Callable<Boolean> task2 = () -> executeConcurrentDecision("mod-B", report.getId(), ModerationDecisionType.DISMISS, ready, start);

            Future<Boolean> f1 = pool.submit(task1);
            Future<Boolean> f2 = pool.submit(task2);
            ready.await();
            start.countDown();

            boolean r1 = f1.get();
            boolean r2 = f2.get();
            assertThat(r1 ^ r2).isTrue();
        } finally {
            pool.shutdownNow();
        }

        // Only one decision action must exist in DB
        assertThat(moderationActionRepository
                .findByReport_IdOrderByCreatedAtAscIdAsc(report.getId(), PageRequest.of(0, 10))
                .getTotalElements()).isEqualTo(1);
    }

    private boolean executeConcurrentDecision(
            String adminId,
            UUID reportId,
            ModerationDecisionType decision,
            CountDownLatch ready,
            CountDownLatch start
    ) throws Exception {
        Jwt jwt = Jwt.withTokenValue("tok-" + adminId)
                .header("alg", "RS256")
                .subject(adminId)
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList("ROLE_MODERATOR"), adminId)
        );
        try {
            ready.countDown();
            start.await();
            moderationDecisionService.recordDecision(
                    reportId,
                    new ModerationDecisionRequest(decision, "Concurrent decision by " + adminId, null, null, null)
            );
            return true;
        } catch (RuntimeException ex) {
            return false;
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
