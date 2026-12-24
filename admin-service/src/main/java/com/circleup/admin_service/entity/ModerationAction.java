package com.circleup.admin_service.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * Immutable moderation action recorded by an administrator/moderator on a {@link Report}.
 */
@Entity
@Immutable
@Table(name = "moderation_actions")
public class ModerationAction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "report_id", nullable = false, updatable = false)
    private Report report;

    @Column(name = "admin_id", nullable = false, length = 64, updatable = false)
    private String adminId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, length = 32, updatable = false)
    private ModerationActionType actionType;

    @Enumerated(EnumType.STRING)
    @Column(name = "previous_status", nullable = false, length = 32, updatable = false)
    private ReportStatus previousStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "new_status", nullable = false, length = 32, updatable = false)
    private ReportStatus newStatus;

    @Column(name = "decision_summary", nullable = false, length = 255, updatable = false)
    private String decisionSummary;

    @Column(name = "rationale", columnDefinition = "text", updatable = false)
    private String rationale;

    @Enumerated(EnumType.STRING)
    @Column(name = "enforcement_instruction", nullable = false, length = 64, updatable = false)
    private EnforcementInstruction enforcementInstruction;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ModerationAction() {
    }

    public ModerationAction(
            Report report,
            String adminId,
            ModerationActionType actionType,
            ReportStatus previousStatus,
            ReportStatus newStatus,
            String decisionSummary,
            String rationale,
            EnforcementInstruction enforcementInstruction
    ) {
        this.report = Objects.requireNonNull(report, "report must not be null");
        this.adminId = Objects.requireNonNull(adminId, "adminId must not be null");
        this.actionType = Objects.requireNonNull(actionType, "actionType must not be null");
        this.previousStatus = Objects.requireNonNull(previousStatus, "previousStatus must not be null");
        this.newStatus = Objects.requireNonNull(newStatus, "newStatus must not be null");
        this.decisionSummary = Objects.requireNonNull(decisionSummary, "decisionSummary must not be null");
        this.rationale = rationale;
        this.enforcementInstruction = enforcementInstruction != null
                ? enforcementInstruction
                : EnforcementInstruction.NONE;
    }

    @PrePersist
    void onCreate() {
        if (this.enforcementInstruction == null) {
            this.enforcementInstruction = EnforcementInstruction.NONE;
        }
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public Report getReport() {
        return report;
    }

    public String getAdminId() {
        return adminId;
    }

    public ModerationActionType getActionType() {
        return actionType;
    }

    public ReportStatus getPreviousStatus() {
        return previousStatus;
    }

    public ReportStatus getNewStatus() {
        return newStatus;
    }

    public String getDecisionSummary() {
        return decisionSummary;
    }

    public String getRationale() {
        return rationale;
    }

    public EnforcementInstruction getEnforcementInstruction() {
        return enforcementInstruction;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
