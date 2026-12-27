package com.circleup.media_service.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;

/**
 * Persistent idempotency ledger for consumed Admin moderation enforcement events,
 * enforcing database uniqueness across both {@code event_id} and {@code moderation_action_id}.
 */
@Entity
@Table(
    name = "processed_moderation_events",
    uniqueConstraints = {
        @UniqueConstraint(name = "uq_processed_moderation_event_id", columnNames = "event_id"),
        @UniqueConstraint(name = "uq_processed_moderation_action_id", columnNames = "moderation_action_id")
    }
)
public class ProcessedModerationEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "moderation_action_id", nullable = false, updatable = false)
    private UUID moderationActionId;

    @Column(name = "report_id", nullable = false, updatable = false)
    private UUID reportId;

    @Column(name = "target_media_id", nullable = false, length = 64, updatable = false)
    private String targetMediaId;

    @Column(name = "media_asset_id", updatable = false)
    private UUID mediaAssetId;

    @Column(name = "actor_id", nullable = false, length = 100, updatable = false)
    private String actorId;

    @Column(name = "enforcement_instruction", nullable = false, length = 64, updatable = false)
    private String enforcementInstruction;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 40, updatable = false)
    private ModerationEnforcementOutcome outcome;

    @Column(name = "correlation_id", length = 100, updatable = false)
    private String correlationId;

    @Column(name = "processed_at", nullable = false, updatable = false)
    private Instant processedAt;

    public ProcessedModerationEvent() {
    }

    @PrePersist
    protected void onCreate() {
        if (this.processedAt == null) {
            this.processedAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getEventId() {
        return eventId;
    }

    public void setEventId(UUID eventId) {
        this.eventId = eventId;
    }

    public UUID getModerationActionId() {
        return moderationActionId;
    }

    public void setModerationActionId(UUID moderationActionId) {
        this.moderationActionId = moderationActionId;
    }

    public UUID getReportId() {
        return reportId;
    }

    public void setReportId(UUID reportId) {
        this.reportId = reportId;
    }

    public String getTargetMediaId() {
        return targetMediaId;
    }

    public void setTargetMediaId(String targetMediaId) {
        this.targetMediaId = targetMediaId;
    }

    public UUID getMediaAssetId() {
        return mediaAssetId;
    }

    public void setMediaAssetId(UUID mediaAssetId) {
        this.mediaAssetId = mediaAssetId;
    }

    public String getActorId() {
        return actorId;
    }

    public void setActorId(String actorId) {
        this.actorId = actorId;
    }

    public String getEnforcementInstruction() {
        return enforcementInstruction;
    }

    public void setEnforcementInstruction(String enforcementInstruction) {
        this.enforcementInstruction = enforcementInstruction;
    }

    public ModerationEnforcementOutcome getOutcome() {
        return outcome;
    }

    public void setOutcome(ModerationEnforcementOutcome outcome) {
        this.outcome = outcome;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }

    public void setProcessedAt(Instant processedAt) {
        this.processedAt = processedAt;
    }
}
