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
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * User-submitted moderation report referencing an external CircleUp resource
 * by opaque identifier and storing its moderation queue lifecycle state.
 */
@Entity
@Table(name = "reports")
public class Report {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "reporter_user_id", nullable = false, length = 64, updatable = false)
    private String reporterUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", nullable = false, length = 32, updatable = false)
    private TargetType targetType;

    @Column(name = "target_id", nullable = false, length = 64, updatable = false)
    private String targetId;

    @Column(name = "target_owner_id", length = 64)
    private String targetOwnerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 64)
    private ReportCategory category;

    @Column(name = "reason", nullable = false, columnDefinition = "text")
    private String reason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "evidence_snapshot", columnDefinition = "jsonb")
    private Map<String, Object> evidenceSnapshot;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private ReportStatus status = ReportStatus.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority", nullable = false, length = 16)
    private ReportPriority priority = ReportPriority.NORMAL;

    @Column(name = "assigned_admin_id", length = 64)
    private String assignedAdminId;

    @Column(name = "resolved_by_admin_id", length = 64)
    private String resolvedByAdminId;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Report() {
    }

    public Report(
            String reporterUserId,
            TargetType targetType,
            String targetId,
            String targetOwnerId,
            ReportCategory category,
            String reason,
            Map<String, Object> evidenceSnapshot,
            ReportPriority priority
    ) {
        this.reporterUserId = reporterUserId;
        this.targetType = targetType;
        this.targetId = targetId;
        this.targetOwnerId = targetOwnerId;
        this.category = category;
        this.reason = reason;
        this.evidenceSnapshot = copyMap(evidenceSnapshot);
        this.status = ReportStatus.PENDING;
        this.priority = priority != null ? priority : ReportPriority.NORMAL;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.status == null) {
            this.status = ReportStatus.PENDING;
        }
        if (this.priority == null) {
            this.priority = ReportPriority.NORMAL;
        }
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    private static Map<String, Object> copyMap(Map<String, Object> source) {
        return source == null ? null : new LinkedHashMap<>(source);
    }

    public UUID getId() {
        return id;
    }

    public String getReporterUserId() {
        return reporterUserId;
    }

    public TargetType getTargetType() {
        return targetType;
    }

    public String getTargetId() {
        return targetId;
    }

    public String getTargetOwnerId() {
        return targetOwnerId;
    }

    public void setTargetOwnerId(String targetOwnerId) {
        this.targetOwnerId = targetOwnerId;
    }

    public ReportCategory getCategory() {
        return category;
    }

    public void setCategory(ReportCategory category) {
        this.category = category;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public Map<String, Object> getEvidenceSnapshot() {
        return evidenceSnapshot == null ? null : Collections.unmodifiableMap(evidenceSnapshot);
    }

    public void setEvidenceSnapshot(Map<String, Object> evidenceSnapshot) {
        this.evidenceSnapshot = copyMap(evidenceSnapshot);
    }

    public ReportStatus getStatus() {
        return status;
    }

    public void setStatus(ReportStatus status) {
        this.status = status;
    }

    public ReportPriority getPriority() {
        return priority;
    }

    public void setPriority(ReportPriority priority) {
        this.priority = priority;
    }

    public String getAssignedAdminId() {
        return assignedAdminId;
    }

    public void setAssignedAdminId(String assignedAdminId) {
        this.assignedAdminId = assignedAdminId;
    }

    public String getResolvedByAdminId() {
        return resolvedByAdminId;
    }

    public void setResolvedByAdminId(String resolvedByAdminId) {
        this.resolvedByAdminId = resolvedByAdminId;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public void setResolvedAt(Instant resolvedAt) {
        this.resolvedAt = resolvedAt;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
