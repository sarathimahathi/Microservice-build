package com.circleup.admin_service.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.circleup.admin_service.PostgresTestcontainersConfig;
import com.circleup.admin_service.TestJwtSupportConfig;
import com.circleup.admin_service.dto.ModerationDecisionRequest;
import com.circleup.admin_service.dto.ModerationDecisionType;
import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.OutboxEvent;
import com.circleup.admin_service.entity.Report;
import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.ReportPriority;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import com.circleup.admin_service.repository.AdminAuditLogRepository;
import com.circleup.admin_service.repository.ModerationActionRepository;
import com.circleup.admin_service.repository.OutboxEventRepository;
import com.circleup.admin_service.repository.ReportRepository;
import com.circleup.admin_service.service.ModerationDecisionService;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest
@Import({PostgresTestcontainersConfig.class, TestJwtSupportConfig.class})
class AdminOutboxRollbackIntegrationTest {

    @Autowired
    private ModerationDecisionService moderationDecisionService;

    @Autowired
    private ReportRepository reportRepository;

    @Autowired
    private ModerationActionRepository moderationActionRepository;

    @Autowired
    private AdminAuditLogRepository adminAuditLogRepository;

    @MockitoSpyBean
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        Mockito.reset(outboxEventRepository);
        jdbcTemplate.execute("DELETE FROM outbox_events");
        jdbcTemplate.execute("DELETE FROM admin_audit_logs");
        jdbcTemplate.execute("DELETE FROM moderation_actions");
        jdbcTemplate.execute("DELETE FROM reports");
    }

    @AfterEach
    void clearSecurity() {
        Mockito.reset(outboxEventRepository);
        SecurityContextHolder.clearContext();
    }

    @Test
    void rollsBackReportActionAndAuditLogWhenOutboxInsertFails() {
        Report saved = reportRepository.saveAndFlush(new Report(
                "reporter-rb",
                TargetType.MEDIA,
                UUID.randomUUID().toString(),
                "owner-rb",
                ReportCategory.INAPPROPRIATE_CONTENT,
                "Testing outbox rollback atomicity.",
                null,
                ReportPriority.HIGH
        ));

        doThrow(new DataAccessResourceFailureException("Simulated outbox write failure"))
                .when(outboxEventRepository).save(any(OutboxEvent.class));

        Jwt adminJwt = Jwt.withTokenValue("tok-admin-rb")
                .header("alg", "RS256")
                .subject("admin-outbox-rb")
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(adminJwt, AuthorityUtils.createAuthorityList("ROLE_ADMIN"), "admin-outbox-rb")
        );

        UUID reportId = saved.getId();
        assertThatThrownBy(() -> moderationDecisionService.recordDecision(
                reportId,
                new ModerationDecisionRequest(
                        ModerationDecisionType.APPROVE,
                        "Remove abusive media",
                        null,
                        EnforcementInstruction.CONTENT_REMOVAL_REQUESTED,
                        0L
                )
        )).isInstanceOf(DataAccessResourceFailureException.class);

        Report reloaded = reportRepository.findById(reportId).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(ReportStatus.PENDING);
        assertThat(reloaded.getResolvedByAdminId()).isNull();
        assertThat(reloaded.getResolvedAt()).isNull();
        assertThat(reloaded.getVersion()).isZero();
        assertThat(moderationActionRepository
                .findByReport_IdOrderByCreatedAtAscIdAsc(reportId, PageRequest.of(0, 10))
                .getTotalElements()).isZero();
        assertThat(adminAuditLogRepository.findAll(PageRequest.of(0, 10)).getTotalElements()).isZero();
        assertThat(outboxEventRepository.findAll()).isEmpty();
    }
}
