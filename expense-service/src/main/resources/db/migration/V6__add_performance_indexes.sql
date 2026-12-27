-- =========================================
-- CIRCLEUP - EXPENSE SERVICE
-- V6: Add composite query indexes for balance and adjustment lookups
-- =========================================

CREATE INDEX IF NOT EXISTS idx_expenses_group_status
    ON expenses(group_id, status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_settlements_group_status
    ON settlements(group_id, status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_expense_adjustments_expense_id
    ON expense_adjustments(expense_id, created_at DESC);
