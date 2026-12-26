package com.circleup.admin_service.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Tracks synchronous gRPC (or future external adapter) enforcement execution and retry state
 * for an approved {@link Report} and its corresponding {@link ModerationAction}.
 */
@Entity
@Table(name = "moderation_enforcement_executions")
public class ModerationEnforcementExecution {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "report_id", nullable = false, updatable = false)
    private UUID reportId;

    @Column(name = "moderation_action_id", nullable = false, updatable = false)
    private UUID moderationActionId;

    @Column(name = "operation_id", nullable = false, unique = true, updatable = false)
    private UUID operationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", nullable = false, length = 30, updatable = false)
    private TargetType targetType;

    @Column(name = "target_id", nullable = false, length = 100, updatable = false)
    private String targetId;

    @Enumerated(EnumType.STRING)
    @Column(name = "enforcement_instruction", nullable = false, length = 64, updatable = false)
    private EnforcementInstruction enforcementInstruction;

    @Column(name = "transport", nullable = false, length = 30)
    private String transport;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private EnforcementExecutionStatus status;

    @Column(name = "target_outcome", length = 64)
    private String targetOutcome;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "last_error_code", length = 64)
    private String lastErrorCode;

    @Column(name = "last_error_message", columnDefinition = "text")
    private String lastErrorMessage;

    @Column(name = "requested_by", nullable = false, length = 100, updatable = false)
    private String requestedBy;

    @Column(name = "correlation_id", length = 100)
    private String correlationId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected ModerationEnforcementExecution() {
    }

    public ModerationEnforcementExecution(
            UUID reportId,
            UUID moderationActionId,
            UUID operationId,
            TargetType targetType,
            String targetId,
            EnforcementInstruction enforcementInstruction,
            String transport,
            EnforcementExecutionStatus status,
            String requestedBy,
            String correlationId
    ) {
        this.reportId = reportId;
        this.moderationActionId = moderationActionId;
        this.operationId = operationId;
        this.targetType = targetType;
        this.targetId = targetId;
        this.enforcementInstruction = enforcementInstruction;
        this.transport = transport;
        this.status = status;
        this.requestedBy = requestedBy;
        this.correlationId = correlationId;
    }

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        if (this.updatedAt == null) {
            this.updatedAt = this.createdAt;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getReportId() {
        return reportId;
    }

    public UUID getModerationActionId() {
        return moderationActionId;
    }

    public UUID getOperationId() {
        return operationId;
    }

    public TargetType getTargetType() {
        return targetType;
    }

    public String getTargetId() {
        return targetId;
    }

    public EnforcementInstruction getEnforcementInstruction() {
        return enforcementInstruction;
    }

    public String getTransport() {
        return transport;
    }

    public void setTransport(String transport) {
        this.transport = transport;
    }

    public EnforcementExecutionStatus getStatus() {
        return status;
    }

    public void setStatus(EnforcementExecutionStatus status) {
        this.status = status;
    }

    public String getTargetOutcome() {
        return targetOutcome;
    }

    public void setTargetOutcome(String targetOutcome) {
        this.targetOutcome = targetOutcome;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public void setAttemptCount(int attemptCount) {
        this.attemptCount = attemptCount;
    }

    public String getLastErrorCode() {
        return lastErrorCode;
    }

    public void setLastErrorCode(String lastErrorCode) {
        this.lastErrorCode = lastErrorCode;
    }

    public String getLastErrorMessage() {
        return lastErrorMessage;
    }

    public void setLastErrorMessage(String lastErrorMessage) {
        this.lastErrorMessage = lastErrorMessage;
    }

    public String getRequestedBy() {
        return requestedBy;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }
}
