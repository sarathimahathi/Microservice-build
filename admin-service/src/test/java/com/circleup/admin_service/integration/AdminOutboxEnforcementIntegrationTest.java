package com.circleup.admin_service.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.circleup.admin_service.PostgresTestcontainersConfig;
import com.circleup.admin_service.TestJwtSupportConfig;
import com.circleup.admin_service.TestJwtSupportConfig.TestJwtTokenFactory;
import com.circleup.admin_service.config.CorrelationIdSupport;
import com.circleup.admin_service.dto.ModerationDecisionRequest;
import com.circleup.admin_service.dto.ModerationDecisionType;
import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.OutboxEvent;
import com.circleup.admin_service.entity.Report;
import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.ReportPriority;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import com.circleup.admin_service.exception.InvalidReportStateTransitionException;
import com.circleup.admin_service.integration.EnforcementDispatchPort.EnforcementDispatchCommand;
import com.circleup.admin_service.repository.OutboxEventRepository;
import com.circleup.admin_service.repository.ReportRepository;
import com.circleup.admin_service.service.ModerationDecisionService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfig.class, TestJwtSupportConfig.class})
@TestPropertySource(properties = {
        "circleup.security.jwt.roles-claim=roles",
        "circleup.security.jwt.role-prefix=ROLE_"
})
class AdminOutboxEnforcementIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestJwtTokenFactory tokenFactory;

    @Autowired
    private ReportRepository reportRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ModerationDecisionService moderationDecisionService;

    @Autowired
    private OutboxEnforcementDispatchAdapter outboxEnforcementDispatchAdapter;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("DELETE FROM outbox_events");
        jdbcTemplate.execute("DELETE FROM admin_audit_logs");
        jdbcTemplate.execute("DELETE FROM moderation_actions");
        jdbcTemplate.execute("DELETE FROM reports");
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void approvedMediaContentRemovalCreatesSingleSafeOutboxEventAndBlocksDuplicateDecisions() throws Exception {
        String modToken = tokenFactory.createToken("mod-media-1", Map.of("roles", List.of("MODERATOR")));
        UUID mediaId = UUID.randomUUID();
        Report report = reportRepository.saveAndFlush(new Report(
                "reporter-1",
                TargetType.MEDIA,
                mediaId.toString(),
                "uploader-owner-1",
                ReportCategory.INAPPROPRIATE_CONTENT,
                "Abusive image reported by group member.",
                null,
                ReportPriority.HIGH
        ));

        String decisionPayload = """
                {
                  "decision": "APPROVE",
                  "reason": "Confirmed inappropriate media content",
                  "rationale": "Violates community guidelines",
                  "enforcementInstruction": "CONTENT_REMOVAL_REQUESTED",
                  "expectedVersion": 0
                }
                """;

        mockMvc.perform(post("/api/v1/admin/reports/{reportId}/decisions", report.getId())
                        .header("Authorization", "Bearer " + modToken)
                        .header(CorrelationIdSupport.HEADER_NAME, "corr-admin-outbox-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(decisionPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newStatus").value("APPROVED"))
                .andExpect(jsonPath("$.enforcementInstruction").value("CONTENT_REMOVAL_REQUESTED"));

        List<OutboxEvent> events = outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("REPORT", report.getId());
        assertThat(events).hasSize(1);

        OutboxEvent event = events.getFirst();
        assertThat(event.getId()).isNotNull();
        assertThat(event.getEventType()).isEqualTo("ADMIN_ENFORCEMENT_REQUESTED");
        assertThat(event.getSchemaVersion()).isEqualTo(1);
        assertThat(event.getAggregateType()).isEqualTo("REPORT");
        assertThat(event.getAggregateId()).isEqualTo(report.getId());
        assertThat(event.getCorrelationId()).isEqualTo("corr-admin-outbox-1");
        assertThat(event.getPublishedAt()).isNull();
        assertThat(event.getRetryCount()).isZero();

        String rawPayload = event.getPayload();
        assertThat(rawPayload)
                .doesNotContain("objectKey")
                .doesNotContain("bucketName")
                .doesNotContain("circleup-media")
                .doesNotContain("presigned")
                .doesNotContain("Bearer")
                .doesNotContain(modToken);

        JsonNode payload = objectMapper.readTree(rawPayload);
        assertThat(payload.get("eventType").asString()).isEqualTo("ADMIN_ENFORCEMENT_REQUESTED");
        assertThat(payload.get("reportId").asString()).isEqualTo(report.getId().toString());
        assertThat(payload.get("moderationActionId").asString()).isNotBlank();
        assertThat(payload.get("targetType").asString()).isEqualTo("MEDIA");
        assertThat(payload.get("targetMediaId").asString()).isEqualTo(mediaId.toString());
        assertThat(payload.get("enforcementInstruction").asString()).isEqualTo("CONTENT_REMOVAL_REQUESTED");
        assertThat(payload.get("actorId").asString()).isEqualTo("mod-media-1");
        assertThat(payload.get("reason").asString()).isEqualTo("Confirmed inappropriate media content");
        assertThat(payload.get("occurredAt").asString()).isNotBlank();
        assertThat(payload.get("correlationId").asString()).isEqualTo("corr-admin-outbox-1");

        // Repeated/duplicate decision attempt is rejected (409) and never creates a second outbox row
        mockMvc.perform(post("/api/v1/admin/reports/{reportId}/decisions", report.getId())
                        .header("Authorization", "Bearer " + modToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(decisionPayload))
                .andExpect(status().isConflict());

        // Direct duplicate adapter call inside transaction also remains idempotent
        UUID actionId = UUID.fromString(payload.get("moderationActionId").asString());
        transactionTemplate.executeWithoutResult(status -> outboxEnforcementDispatchAdapter.recordPendingEnforcement(
                new EnforcementDispatchCommand(
                        report.getId(),
                        actionId,
                        ReportStatus.APPROVED,
                        TargetType.MEDIA,
                        mediaId.toString(),
                        EnforcementInstruction.CONTENT_REMOVAL_REQUESTED,
                        "mod-media-1",
                        "Duplicate replay",
                        Instant.now()
                )
        ));

        assertThat(outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("REPORT", report.getId()))
                .hasSize(1);
    }

    @Test
    void doesNotCreateOutboxEventForDismissedNonMediaOrOtherInstructions() {
        authenticateAsAdmin("admin-filter-1");

        // 1. Dismissed MEDIA report -> no outbox event
        Report dismissedMedia = reportRepository.saveAndFlush(new Report(
                "rep-1", TargetType.MEDIA, UUID.randomUUID().toString(), "owner-1",
                ReportCategory.SPAM, "False positive report.", null, ReportPriority.LOW));
        moderationDecisionService.recordDecision(
                dismissedMedia.getId(),
                new ModerationDecisionRequest(
                        ModerationDecisionType.DISMISS, "No violation found", null, EnforcementInstruction.NONE, 0L)
        );

        // 2. Approved non-MEDIA target (GROUP) with CONTENT_REMOVAL_REQUESTED -> no media enforcement outbox event
        Report nonMedia = reportRepository.saveAndFlush(new Report(
                "rep-2", TargetType.GROUP, "grp-99", "owner-2",
                ReportCategory.HARASSMENT, "Abusive group description.", null, ReportPriority.NORMAL));
        moderationDecisionService.recordDecision(
                nonMedia.getId(),
                new ModerationDecisionRequest(
                        ModerationDecisionType.APPROVE, "Group removal requested", null,
                        EnforcementInstruction.CONTENT_REMOVAL_REQUESTED, 0L)
        );

        // 3. Approved MEDIA target with other enforcement instruction (USER_WARNED / NONE) -> no outbox event
        Report otherInstruction = reportRepository.saveAndFlush(new Report(
                "rep-3", TargetType.MEDIA, UUID.randomUUID().toString(), "owner-3",
                ReportCategory.OTHER, "Borderline caption warning.", null, ReportPriority.NORMAL));
        moderationDecisionService.recordDecision(
                otherInstruction.getId(),
                new ModerationDecisionRequest(
                        ModerationDecisionType.APPROVE, "Warn uploader instead", null,
                        EnforcementInstruction.USER_WARNED, 0L)
        );

        // 4. Invalid decision (DISMISS with CONTENT_REMOVAL_REQUESTED) -> throws and emits nothing
        Report invalidDecision = reportRepository.saveAndFlush(new Report(
                "rep-4", TargetType.MEDIA, UUID.randomUUID().toString(), "owner-4",
                ReportCategory.INAPPROPRIATE_CONTENT, "Should fail validation.", null, ReportPriority.NORMAL));
        assertThatThrownBy(() -> moderationDecisionService.recordDecision(
                invalidDecision.getId(),
                new ModerationDecisionRequest(
                        ModerationDecisionType.DISMISS, "Invalid combination", null,
                        EnforcementInstruction.CONTENT_REMOVAL_REQUESTED, 0L)
        )).isInstanceOf(IllegalArgumentException.class);

        // 5. Duplicate transition rejection -> emits nothing
        assertThatThrownBy(() -> moderationDecisionService.recordDecision(
                dismissedMedia.getId(),
                new ModerationDecisionRequest(
                        ModerationDecisionType.APPROVE, "Already dismissed", null,
                        EnforcementInstruction.CONTENT_REMOVAL_REQUESTED, null)
        )).isInstanceOf(InvalidReportStateTransitionException.class);

        assertThat(outboxEventRepository.findAll()).isEmpty();
    }

    private void authenticateAsAdmin(String adminId) {
        Jwt jwt = Jwt.withTokenValue("tok-" + adminId)
                .header("alg", "RS256")
                .subject(adminId)
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList("ROLE_ADMIN"), adminId)
        );
    }
}
