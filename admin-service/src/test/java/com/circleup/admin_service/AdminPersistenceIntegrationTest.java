package com.circleup.admin_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.circleup.admin_service.entity.AdminAuditLog;
import com.circleup.admin_service.entity.EnforcementInstruction;
import com.circleup.admin_service.entity.ModerationAction;
import com.circleup.admin_service.entity.ModerationActionType;
import com.circleup.admin_service.entity.Report;
import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.ReportPriority;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.entity.TargetType;
import com.circleup.admin_service.repository.AdminAuditLogRepository;
import com.circleup.admin_service.repository.ModerationActionRepository;
import com.circleup.admin_service.repository.ReportRepository;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

@SpringBootTest
@Import({PostgresTestcontainersConfig.class, TestJwtSupportConfig.class})
class AdminPersistenceIntegrationTest {

    @Autowired
    private ReportRepository reportRepository;

    @Autowired
    private ModerationActionRepository moderationActionRepository;

    @Autowired
    private AdminAuditLogRepository adminAuditLogRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("DELETE FROM admin_audit_logs");
        jdbcTemplate.execute("DELETE FROM moderation_actions");
        jdbcTemplate.execute("DELETE FROM reports");
    }

    @Test
    void persistsAndRetrievesReportWithJsonbEvidenceSnapshot() {
        Map<String, Object> evidence = Map.of(
                "capturedAmount", 149.95,
                "currency", "USD",
                "tags", List.of("duplicate", "suspicious"),
                "nested", Map.of("groupName", "Weekend Trip", "flagged", true)
        );

        Report report = new Report(
                "user-101",
                TargetType.EXPENSE,
                "exp-9001",
                "user-202",
                ReportCategory.MISUSE_OF_EXPENSE,
                "Duplicate expense submitted for the same receipt.",
                evidence,
                ReportPriority.HIGH
        );

        Report saved = reportRepository.saveAndFlush(report);
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getStatus()).isEqualTo(ReportStatus.PENDING);
        assertThat(saved.getPriority()).isEqualTo(ReportPriority.HIGH);
        assertThat(saved.getVersion()).isZero();
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getUpdatedAt()).isNotNull();

        Report reloaded = reportRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getReporterUserId()).isEqualTo("user-101");
        assertThat(reloaded.getTargetType()).isEqualTo(TargetType.EXPENSE);
        assertThat(reloaded.getTargetId()).isEqualTo("exp-9001");
        assertThat(reloaded.getTargetOwnerId()).isEqualTo("user-202");
        assertThat(reloaded.getCategory()).isEqualTo(ReportCategory.MISUSE_OF_EXPENSE);
        assertThat(reloaded.getEvidenceSnapshot())
                .containsEntry("currency", "USD")
                .containsKey("nested");
        assertThat(reloaded.getEvidenceSnapshot().get("tags")).isEqualTo(List.of("duplicate", "suspicious"));
    }

    @Test
    void persistsModerationActionLinkedToReportAndQueriesByReportAndAdmin() {
        Report report = reportRepository.saveAndFlush(new Report(
                "user-101",
                TargetType.MEDIA,
                "media-55",
                "user-303",
                ReportCategory.INAPPROPRIATE_CONTENT,
                "Offensive image uploaded to group album.",
                null,
                ReportPriority.URGENT
        ));

        ModerationAction action = new ModerationAction(
                report,
                "admin-1",
                ModerationActionType.APPROVE_REPORT,
                ReportStatus.PENDING,
                ReportStatus.APPROVED,
                "Confirmed policy violation",
                "Image violates community content standards.",
                EnforcementInstruction.CONTENT_REMOVAL_REQUESTED
        );

        ModerationAction savedAction = moderationActionRepository.save(action);
        assertThat(savedAction.getId()).isNotNull();
        assertThat(savedAction.getCreatedAt()).isNotNull();

        Page<ModerationAction> byReport = moderationActionRepository
                .findByReport_IdOrderByCreatedAtDesc(report.getId(), PageRequest.of(0, 10));
        assertThat(byReport.getTotalElements()).isEqualTo(1);
        assertThat(byReport.getContent().getFirst().getEnforcementInstruction())
                .isEqualTo(EnforcementInstruction.CONTENT_REMOVAL_REQUESTED);

        Page<ModerationAction> byAdmin = moderationActionRepository
                .findByAdminIdOrderByCreatedAtDesc("admin-1", PageRequest.of(0, 10));
        assertThat(byAdmin.getTotalElements()).isEqualTo(1);
    }

    @Test
    void persistsAdminAuditLogWithJsonbBeforeAndAfterStatesAndSupportsQueries() {
        UUID entityId = UUID.randomUUID();
        AdminAuditLog auditLog = new AdminAuditLog(
                "admin-42",
                "ROLE_ADMIN,ROLE_MODERATOR",
                "MODERATION_DECISION_RECORDED",
                "REPORT",
                entityId,
                "corr-abc-123",
                "10.0.0.15",
                Map.of("status", "PENDING", "priority", "NORMAL"),
                Map.of("status", "APPROVED", "resolvedBy", "admin-42")
        );

        AdminAuditLog saved = adminAuditLogRepository.save(auditLog);
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getCreatedAt()).isNotNull();

        AdminAuditLog reloaded = adminAuditLogRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getBeforeState()).containsEntry("status", "PENDING");
        assertThat(reloaded.getAfterState()).containsEntry("status", "APPROVED");

        assertThat(adminAuditLogRepository.findAll(PageRequest.of(0, 10)).getTotalElements()).isEqualTo(1);
        assertThat(adminAuditLogRepository
                .findByEntityTypeAndEntityIdOrderByCreatedAtDesc("REPORT", entityId, PageRequest.of(0, 10))
                .getTotalElements()).isEqualTo(1);
        assertThat(adminAuditLogRepository
                .findByActorIdOrderByCreatedAtDesc("admin-42", PageRequest.of(0, 10))
                .getTotalElements()).isEqualTo(1);
        assertThat(adminAuditLogRepository
                .findByEventTypeOrderByCreatedAtDesc("MODERATION_DECISION_RECORDED", PageRequest.of(0, 10))
                .getTotalElements()).isEqualTo(1);
    }

    @Test
    void rejectsDuplicateActiveReportFromSameReporterForSameTarget() {
        Report first = reportRepository.saveAndFlush(new Report(
                "user-1",
                TargetType.GROUP,
                "group-77",
                "user-9",
                ReportCategory.SPAM,
                "Spam group invitations.",
                null,
                ReportPriority.NORMAL
        ));

        Report duplicateWhilePending = new Report(
                "user-1",
                TargetType.GROUP,
                "group-77",
                "user-9",
                ReportCategory.HARASSMENT,
                "Second active report should fail.",
                null,
                ReportPriority.HIGH
        );

        assertThatThrownBy(() -> reportRepository.saveAndFlush(duplicateWhilePending))
                .isInstanceOf(DataIntegrityViolationException.class);

        first.setStatus(ReportStatus.UNDER_REVIEW);
        first.setAssignedAdminId("admin-1");
        reportRepository.saveAndFlush(first);

        Report duplicateWhileUnderReview = new Report(
                "user-1",
                TargetType.GROUP,
                "group-77",
                "user-9",
                ReportCategory.SPAM,
                "Duplicate while under review should also fail.",
                null,
                ReportPriority.NORMAL
        );

        assertThatThrownBy(() -> reportRepository.saveAndFlush(duplicateWhileUnderReview))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void allowsMultipleUsersToReportSameTarget() {
        reportRepository.saveAndFlush(new Report(
                "user-1",
                TargetType.USER,
                "user-target",
                "user-target",
                ReportCategory.IMPERSONATION,
                "Impersonating another group member.",
                null,
                ReportPriority.NORMAL
        ));

        reportRepository.saveAndFlush(new Report(
                "user-2",
                TargetType.USER,
                "user-target",
                "user-target",
                ReportCategory.HARASSMENT,
                "Sending abusive messages.",
                null,
                ReportPriority.HIGH
        ));

        Page<Report> reportsForTarget = reportRepository.findByTargetTypeAndTargetIdOrderByCreatedAtDesc(
                TargetType.USER,
                "user-target",
                PageRequest.of(0, 10)
        );
        assertThat(reportsForTarget.getTotalElements()).isEqualTo(2);
    }

    @Test
    void allowsNewReportAfterEarlierReportBecomesTerminal() {
        Report first = reportRepository.saveAndFlush(new Report(
                "user-1",
                TargetType.EXPENSE,
                "exp-500",
                "user-2",
                ReportCategory.FRAUD,
                "Suspicious expense claim.",
                null,
                ReportPriority.NORMAL
        ));

        first.setStatus(ReportStatus.DISMISSED);
        first.setResolvedByAdminId("admin-1");
        first.setResolvedAt(Instant.now());
        reportRepository.saveAndFlush(first);

        Report second = reportRepository.saveAndFlush(new Report(
                "user-1",
                TargetType.EXPENSE,
                "exp-500",
                "user-2",
                ReportCategory.FRAUD,
                "Re-reported after new evidence emerged.",
                Map.of("reopenedContext", true),
                ReportPriority.HIGH
        ));
        second.setStatus(ReportStatus.APPROVED);
        second.setResolvedByAdminId("admin-1");
        second.setResolvedAt(Instant.now());
        reportRepository.saveAndFlush(second);

        Report third = reportRepository.saveAndFlush(new Report(
                "user-1",
                TargetType.EXPENSE,
                "exp-500",
                "user-2",
                ReportCategory.OTHER,
                "Allowed again because earlier reports are terminal.",
                null,
                ReportPriority.LOW
        ));

        assertThat(third.getId()).isNotNull();
        assertThat(reportRepository.findByReporterUserIdOrderByCreatedAtDesc("user-1", PageRequest.of(0, 10))
                .getTotalElements()).isEqualTo(3);
    }

    @Test
    void enforcesForeignKeyRestrictionsAndKeepsAuditLogsIndependent() {
        UUID missingReportId = UUID.randomUUID();
        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO moderation_actions (
                    id, report_id, admin_id, action_type, previous_status,
                    new_status, decision_summary, enforcement_instruction, created_at
                ) VALUES (?, ?, 'admin-1', 'APPROVE_REPORT', 'PENDING', 'APPROVED', 'Summary', 'NONE', now())
                """,
                UUID.randomUUID(),
                missingReportId
        )).isInstanceOf(DataIntegrityViolationException.class);

        Report report = reportRepository.saveAndFlush(new Report(
                "user-1",
                TargetType.COMMENT,
                "comment-88",
                "user-2",
                ReportCategory.HARASSMENT,
                "Abusive comment.",
                null,
                ReportPriority.NORMAL
        ));

        moderationActionRepository.save(new ModerationAction(
                report,
                "admin-1",
                ModerationActionType.START_REVIEW,
                ReportStatus.PENDING,
                ReportStatus.UNDER_REVIEW,
                "Assigned for review",
                null,
                EnforcementInstruction.NONE
        ));

        AdminAuditLog auditLog = adminAuditLogRepository.save(new AdminAuditLog(
                "admin-1",
                "ROLE_ADMIN",
                "REPORT_CLAIMED",
                "REPORT",
                report.getId(),
                "corr-1",
                "127.0.0.1",
                Map.of("status", "PENDING"),
                Map.of("status", "UNDER_REVIEW")
        ));

        assertThatThrownBy(() -> reportRepository.deleteById(report.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(adminAuditLogRepository.findById(auditLog.getId())).isPresent();
    }

    @Test
    void throwsOptimisticLockingFailureOnConcurrentReportUpdate() {
        Report saved = reportRepository.saveAndFlush(new Report(
                "user-1",
                TargetType.MEDIA,
                "media-77",
                "user-2",
                ReportCategory.SPAM,
                "Spam attachment.",
                null,
                ReportPriority.NORMAL
        ));

        Report firstReader = reportRepository.findById(saved.getId()).orElseThrow();
        Report secondReader = reportRepository.findById(saved.getId()).orElseThrow();

        firstReader.setStatus(ReportStatus.UNDER_REVIEW);
        firstReader.setAssignedAdminId("admin-1");
        reportRepository.saveAndFlush(firstReader);

        secondReader.setStatus(ReportStatus.UNDER_REVIEW);
        secondReader.setAssignedAdminId("admin-2");
        assertThatThrownBy(() -> reportRepository.saveAndFlush(secondReader))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    void executesReportRepositoryFilterQueriesAndCheckConstraints() {
        Report pending = reportRepository.saveAndFlush(new Report(
                "user-1",
                TargetType.EXPENSE,
                "exp-1",
                "user-2",
                ReportCategory.FRAUD,
                "Valid reason text.",
                null,
                ReportPriority.NORMAL
        ));

        Report underReview = new Report(
                "user-2",
                TargetType.GROUP,
                "grp-1",
                "user-3",
                ReportCategory.SPAM,
                "Another valid reason.",
                null,
                ReportPriority.HIGH
        );
        underReview.setStatus(ReportStatus.UNDER_REVIEW);
        underReview.setAssignedAdminId("admin-9");
        reportRepository.saveAndFlush(underReview);

        assertThat(reportRepository.findByStatus(ReportStatus.PENDING, PageRequest.of(0, 10)).getContent())
                .extracting(Report::getId)
                .containsExactly(pending.getId());

        assertThat(reportRepository.findByAssignedAdminIdAndStatus(
                "admin-9", ReportStatus.UNDER_REVIEW, PageRequest.of(0, 10)
        ).getTotalElements()).isEqualTo(1);

        assertThat(reportRepository.existsByReporterUserIdAndTargetTypeAndTargetIdAndStatusIn(
                "user-1",
                TargetType.EXPENSE,
                "exp-1",
                List.of(ReportStatus.PENDING, ReportStatus.UNDER_REVIEW)
        )).isTrue();

        assertThatThrownBy(() -> reportRepository.saveAndFlush(new Report(
                "user-3",
                TargetType.EXPENSE,
                "exp-2",
                null,
                ReportCategory.OTHER,
                "   ",
                null,
                ReportPriority.LOW
        ))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void appendOnlyRepositoriesDoNotExposeDeleteOperations() {
        List<String> actionMethods = Arrays.stream(ModerationActionRepository.class.getMethods())
                .map(Method::getName)
                .toList();
        List<String> auditMethods = Arrays.stream(AdminAuditLogRepository.class.getMethods())
                .map(Method::getName)
                .toList();

        assertThat(actionMethods).noneMatch(name -> name.startsWith("delete"));
        assertThat(auditMethods).noneMatch(name -> name.startsWith("delete"));
    }
}
