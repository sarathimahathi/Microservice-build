CREATE TABLE moderation_enforcement_executions (
    id UUID PRIMARY KEY,
    report_id UUID NOT NULL REFERENCES reports(id),
    moderation_action_id UUID NOT NULL REFERENCES moderation_actions(id),
    operation_id UUID NOT NULL UNIQUE,
    target_type VARCHAR(30) NOT NULL,
    target_id VARCHAR(100) NOT NULL,
    enforcement_instruction VARCHAR(64) NOT NULL,
    transport VARCHAR(30) NOT NULL,
    status VARCHAR(30) NOT NULL,
    target_outcome VARCHAR(64),
    attempt_count INTEGER NOT NULL DEFAULT 0,
    last_error_code VARCHAR(64),
    last_error_message TEXT,
    requested_by VARCHAR(100) NOT NULL,
    correlation_id VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ
);

CREATE INDEX idx_mod_enforcement_report_created
    ON moderation_enforcement_executions (report_id, created_at DESC);

CREATE INDEX idx_mod_enforcement_action
    ON moderation_enforcement_executions (moderation_action_id);

CREATE INDEX idx_mod_enforcement_status
    ON moderation_enforcement_executions (status, updated_at);
