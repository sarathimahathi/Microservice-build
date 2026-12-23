-- =========================================
-- CIRCLEUP - EXPENSE SERVICE
-- V2: Create expense adjustment shares table
-- =========================================

CREATE TABLE expense_adjustment_shares (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    adjustment_id UUID NOT NULL REFERENCES expense_adjustments(id),
    user_id VARCHAR(100) NOT NULL,
    share_delta_minor BIGINT NOT NULL,

    CONSTRAINT uq_expense_adjustment_share UNIQUE (adjustment_id, user_id)
);

CREATE INDEX idx_expense_adjustment_shares_adjustment_id
    ON expense_adjustment_shares(adjustment_id);

CREATE INDEX idx_expense_adjustment_shares_user_id
    ON expense_adjustment_shares(user_id);
