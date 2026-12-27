package com.circleup.admin_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.circleup.admin_service.PostgresTestcontainersConfig;
import com.circleup.admin_service.TestJwtSupportConfig;
import com.circleup.admin_service.dto.ModerationDecisionRequest;
import com.circleup.admin_service.dto.ModerationDecisionType;
import com.circleup.admin_service.entity.Report;
import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.ReportPriority;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import com.circleup.admin_service.repository.ModerationActionRepository;
import com.circleup.admin_service.repository.ReportRepository;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@Import({PostgresTestcontainersConfig.class, TestJwtSupportConfig.class})
class ModerationTransactionRollbackTest {

    @Autowired
    private ModerationDecisionService moderationDecisionService;

    @Autowired
    private ReportRepository reportRepository;

    @Autowired
    private ModerationActionRepository moderationActionRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private AuditLogService auditLogService;

    @BeforeEach
    void setup() {
        jdbcTemplate.execute("DELETE FROM admin_audit_logs");
        jdbcTemplate.execute("DELETE FROM moderation_actions");
        jdbcTemplate.execute("DELETE FROM reports");
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rollsBackReportUpdateAndModerationActionWhenAuditLogPersistenceFails() {
        Report saved = reportRepository.saveAndFlush(new Report(
                "user-1",
                TargetType.GROUP,
                "grp-rollback",
                "user-2",
                ReportCategory.HARASSMENT,
                "Testing rollback atomicity.",
                null,
                ReportPriority.HIGH
        ));

        doThrow(new IllegalStateException("Simulated audit log persistence failure"))
                .when(auditLogService)
                .recordEvent(any(), any(), any(), any(), any(), any());

        Jwt adminJwt = Jwt.withTokenValue("tok-admin")
                .header("alg", "RS256")
                .subject("admin-rollback")
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(adminJwt, AuthorityUtils.createAuthorityList("ROLE_ADMIN"), "admin-rollback")
        );

        UUID reportId = saved.getId();
        assertThatThrownBy(() -> moderationDecisionService.recordDecision(
                reportId,
                new ModerationDecisionRequest(ModerationDecisionType.APPROVE, "Should roll back", null, null, null)
        )).isInstanceOf(IllegalStateException.class);

        Report reloaded = reportRepository.findById(reportId).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(ReportStatus.PENDING);
        assertThat(reloaded.getResolvedByAdminId()).isNull();
        assertThat(reloaded.getVersion()).isZero();
        assertThat(moderationActionRepository
                .findByReport_IdOrderByCreatedAtAscIdAsc(reportId, PageRequest.of(0, 10))
                .getTotalElements()).isZero();
    }
}
