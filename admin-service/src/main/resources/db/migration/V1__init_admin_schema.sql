-- CircleUp Admin Service initial PostgreSQL schema
-- Tables: reports, moderation_actions, admin_audit_logs

CREATE TABLE reports (
    id UUID PRIMARY KEY,
    reporter_user_id VARCHAR(64) NOT NULL,
    target_type VARCHAR(32) NOT NULL,
    target_id VARCHAR(64) NOT NULL,
    target_owner_id VARCHAR(64),
    category VARCHAR(64) NOT NULL,
    reason TEXT NOT NULL,
    evidence_snapshot JSONB,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    priority VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
    assigned_admin_id VARCHAR(64),
    resolved_by_admin_id VARCHAR(64),
    resolved_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_reports_reporter_not_blank CHECK (char_length(trim(reporter_user_id)) > 0),
    CONSTRAINT chk_reports_target_id_not_blank CHECK (char_length(trim(target_id)) > 0),
    CONSTRAINT chk_reports_reason_not_blank CHECK (char_length(trim(reason)) > 0),
    CONSTRAINT chk_reports_target_type CHECK (
        target_type IN ('USER', 'GROUP', 'EXPENSE', 'MEDIA', 'COMMENT')
    ),
    CONSTRAINT chk_reports_category CHECK (
        category IN (
            'SPAM',
            'HARASSMENT',
            'FRAUD',
            'INAPPROPRIATE_CONTENT',
            'MISUSE_OF_EXPENSE',
            'IMPERSONATION',
            'OTHER'
        )
    ),
    CONSTRAINT chk_reports_status CHECK (
        status IN ('PENDING', 'UNDER_REVIEW', 'APPROVED', 'DISMISSED')
    ),
    CONSTRAINT chk_reports_priority CHECK (
        priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')
    )
);

-- Allow multiple users to report the same target and allow re-reporting after
-- a previous report reaches a terminal state (APPROVED/DISMISSED), while
-- preventing duplicate active reports by the same reporter for the same target.
CREATE UNIQUE INDEX uq_reports_active_reporter_target
    ON reports (reporter_user_id, target_type, target_id)
    WHERE status IN ('PENDING', 'UNDER_REVIEW');

CREATE INDEX idx_reports_queue
    ON reports (status, priority, created_at ASC);

CREATE INDEX idx_reports_target
    ON reports (target_type, target_id, created_at DESC);

CREATE INDEX idx_reports_assigned_admin
    ON reports (assigned_admin_id, status);

CREATE INDEX idx_reports_reporter
    ON reports (reporter_user_id, created_at DESC);

CREATE TABLE moderation_actions (
    id UUID PRIMARY KEY,
    report_id UUID NOT NULL,
    admin_id VARCHAR(64) NOT NULL,
    action_type VARCHAR(32) NOT NULL,
    previous_status VARCHAR(32) NOT NULL,
    new_status VARCHAR(32) NOT NULL,
    decision_summary VARCHAR(255) NOT NULL,
    rationale TEXT,
    enforcement_instruction VARCHAR(64) NOT NULL DEFAULT 'NONE',
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_moderation_actions_report
        FOREIGN KEY (report_id) REFERENCES reports (id) ON DELETE RESTRICT,
    CONSTRAINT chk_moderation_actions_admin_not_blank CHECK (char_length(trim(admin_id)) > 0),
    CONSTRAINT chk_moderation_actions_summary_not_blank CHECK (char_length(trim(decision_summary)) > 0),
    CONSTRAINT chk_moderation_actions_type CHECK (
        action_type IN (
            'START_REVIEW',
            'RELEASE_TO_QUEUE',
            'APPROVE_REPORT',
            'DISMISS_REPORT',
            'CHANGE_PRIORITY'
        )
    ),
    CONSTRAINT chk_moderation_actions_prev_status CHECK (
        previous_status IN ('PENDING', 'UNDER_REVIEW', 'APPROVED', 'DISMISSED')
    ),
    CONSTRAINT chk_moderation_actions_new_status CHECK (
        new_status IN ('PENDING', 'UNDER_REVIEW', 'APPROVED', 'DISMISSED')
    ),
    CONSTRAINT chk_moderation_actions_enforcement CHECK (
        enforcement_instruction IN (
            'NONE',
            'CONTENT_REMOVAL_REQUESTED',
            'USER_WARNED',
            'USER_SUSPENSION_REQUESTED',
            'GROUP_RESTRICTED'
        )
    )
);

CREATE INDEX idx_moderation_actions_report_created
    ON moderation_actions (report_id, created_at DESC);

CREATE INDEX idx_moderation_actions_admin_created
    ON moderation_actions (admin_id, created_at DESC);

CREATE TABLE admin_audit_logs (
    id UUID PRIMARY KEY,
    actor_id VARCHAR(64) NOT NULL,
    actor_roles VARCHAR(255) NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    entity_type VARCHAR(32) NOT NULL,
    entity_id UUID NOT NULL,
    correlation_id VARCHAR(64),
    source_ip VARCHAR(45),
    before_state JSONB,
    after_state JSONB,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_admin_audit_logs_actor_not_blank CHECK (char_length(trim(actor_id)) > 0),
    CONSTRAINT chk_admin_audit_logs_roles_not_blank CHECK (char_length(trim(actor_roles)) > 0),
    CONSTRAINT chk_admin_audit_logs_event_not_blank CHECK (char_length(trim(event_type)) > 0),
    CONSTRAINT chk_admin_audit_logs_entity_type_not_blank CHECK (char_length(trim(entity_type)) > 0)
);

CREATE INDEX idx_admin_audit_logs_entity
    ON admin_audit_logs (entity_type, entity_id, created_at DESC);

CREATE INDEX idx_admin_audit_logs_actor
    ON admin_audit_logs (actor_id, created_at DESC);

CREATE INDEX idx_admin_audit_logs_event
    ON admin_audit_logs (event_type, created_at DESC);

CREATE INDEX idx_admin_audit_logs_created
    ON admin_audit_logs (created_at DESC);
