-- =========================================
-- CIRCLEUP - EXPENSE SERVICE
-- V1: Create initial database schema
-- =========================================

-- 1. EXPENSES
CREATE TABLE expenses (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    group_id VARCHAR(100) NOT NULL,
    payer_user_id VARCHAR(100) NOT NULL,
    description VARCHAR(255) NOT NULL,
    amount_minor BIGINT NOT NULL CHECK (amount_minor > 0),
    currency VARCHAR(3) NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'CANCELLED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 2. EXPENSE PARTICIPANTS
CREATE TABLE expense_participants (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    expense_id UUID NOT NULL REFERENCES expenses(id),
    user_id VARCHAR(100) NOT NULL,
    role VARCHAR(20) NOT NULL DEFAULT 'PARTICIPANT'
        CHECK (role IN ('PAYER', 'PARTICIPANT')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uq_expense_participant UNIQUE (expense_id, user_id)
);

-- 3. EXPENSE SHARES
CREATE TABLE expense_shares (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    expense_id UUID NOT NULL REFERENCES expenses(id),
    user_id VARCHAR(100) NOT NULL,
    share_minor BIGINT NOT NULL CHECK (share_minor >= 0),
    split_type VARCHAR(20) NOT NULL
        CHECK (split_type IN ('EQUAL', 'CUSTOM', 'PERCENTAGE')),
    percentage_basis_points INTEGER
        CHECK (
            percentage_basis_points IS NULL
            OR percentage_basis_points BETWEEN 0 AND 10000
        ),

    CONSTRAINT uq_expense_share UNIQUE (expense_id, user_id)
);

-- 4. SETTLEMENTS
CREATE TABLE settlements (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    group_id VARCHAR(100) NOT NULL,
    from_user_id VARCHAR(100) NOT NULL,
    to_user_id VARCHAR(100) NOT NULL,
    amount_minor BIGINT NOT NULL CHECK (amount_minor > 0),
    currency VARCHAR(3) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'RECORDED'
        CHECK (status IN ('RECORDED', 'CANCELLED')),
    created_by VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_settlement_users
        CHECK (from_user_id <> to_user_id)
);

-- 5. EXPENSE ADJUSTMENTS
CREATE TABLE expense_adjustments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    expense_id UUID NOT NULL REFERENCES expenses(id),
    reason TEXT NOT NULL,
    amount_delta_minor BIGINT NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 6. EXPENSE AUDIT LOG
CREATE TABLE expense_audit_log (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_user_id VARCHAR(100) NOT NULL,
    action VARCHAR(100) NOT NULL,
    target_id UUID NOT NULL,
    reason TEXT,
    metadata JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 7. OUTBOX EVENTS
CREATE TABLE outbox_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_type VARCHAR(150) NOT NULL,
    aggregate_id UUID NOT NULL,
    schema_version INTEGER NOT NULL DEFAULT 1,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMPTZ
);

-- =========================================
-- INDEXES
-- =========================================

CREATE INDEX idx_expenses_group_id
    ON expenses(group_id);

CREATE INDEX idx_expenses_payer_user_id
    ON expenses(payer_user_id);

CREATE INDEX idx_expenses_created_at
    ON expenses(created_at);

CREATE INDEX idx_expense_participants_user_id
    ON expense_participants(user_id);

CREATE INDEX idx_expense_shares_user_id
    ON expense_shares(user_id);

CREATE INDEX idx_settlements_group_id
    ON settlements(group_id);

CREATE INDEX idx_outbox_unpublished
    ON outbox_events(created_at)
    WHERE published_at IS NULL;