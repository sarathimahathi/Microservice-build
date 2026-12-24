package com.circleup.admin_service.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Append-only administrative audit record stored independently of operational
 * foreign-key cascades so audit history remains intact.
 */
@Entity
@Immutable
@Table(name = "admin_audit_logs")
public class AdminAuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "actor_id", nullable = false, length = 64, updatable = false)
    private String actorId;

    @Column(name = "actor_roles", nullable = false, length = 255, updatable = false)
    private String actorRoles;

    @Column(name = "event_type", nullable = false, length = 64, updatable = false)
    private String eventType;

    @Column(name = "entity_type", nullable = false, length = 32, updatable = false)
    private String entityType;

    @Column(name = "entity_id", nullable = false, updatable = false)
    private UUID entityId;

    @Column(name = "correlation_id", length = 64, updatable = false)
    private String correlationId;

    @Column(name = "source_ip", length = 45, updatable = false)
    private String sourceIp;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "before_state", columnDefinition = "jsonb", updatable = false)
    private Map<String, Object> beforeState;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "after_state", columnDefinition = "jsonb", updatable = false)
    private Map<String, Object> afterState;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AdminAuditLog() {
    }

    public AdminAuditLog(
            String actorId,
            String actorRoles,
            String eventType,
            String entityType,
            UUID entityId,
            String correlationId,
            String sourceIp,
            Map<String, Object> beforeState,
            Map<String, Object> afterState
    ) {
        this.actorId = Objects.requireNonNull(actorId, "actorId must not be null");
        this.actorRoles = Objects.requireNonNull(actorRoles, "actorRoles must not be null");
        this.eventType = Objects.requireNonNull(eventType, "eventType must not be null");
        this.entityType = Objects.requireNonNull(entityType, "entityType must not be null");
        this.entityId = Objects.requireNonNull(entityId, "entityId must not be null");
        this.correlationId = correlationId;
        this.sourceIp = sourceIp;
        this.beforeState = copyMap(beforeState);
        this.afterState = copyMap(afterState);
    }

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    private static Map<String, Object> copyMap(Map<String, Object> source) {
        return source == null ? null : new LinkedHashMap<>(source);
    }

    public UUID getId() {
        return id;
    }

    public String getActorId() {
        return actorId;
    }

    public String getActorRoles() {
        return actorRoles;
    }

    public String getEventType() {
        return eventType;
    }

    public String getEntityType() {
        return entityType;
    }

    public UUID getEntityId() {
        return entityId;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public String getSourceIp() {
        return sourceIp;
    }

    public Map<String, Object> getBeforeState() {
        return beforeState == null ? null : Collections.unmodifiableMap(beforeState);
    }

    public Map<String, Object> getAfterState() {
        return afterState == null ? null : Collections.unmodifiableMap(afterState);
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
