CREATE TABLE IF NOT EXISTS circle_groups (
    id UUID PRIMARY KEY,
    group_name VARCHAR(100) NOT NULL,
    owner_id UUID NOT NULL,
    region VARCHAR(100),
    organization VARCHAR(100),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE IF NOT EXISTS group_memberships (
    group_id UUID NOT NULL REFERENCES circle_groups(id),
    user_id UUID NOT NULL,
    membership_id UUID NOT NULL UNIQUE,
    active BOOLEAN NOT NULL,
    joined_at TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked_at TIMESTAMP WITH TIME ZONE,
    PRIMARY KEY (group_id, user_id)
);
CREATE INDEX IF NOT EXISTS memberships_by_user ON group_memberships(user_id, active);

CREATE TABLE IF NOT EXISTS group_invitations (
    token_hash VARCHAR(64) PRIMARY KEY,
    id UUID NOT NULL UNIQUE,
    group_id UUID NOT NULL REFERENCES circle_groups(id),
    target_user_id UUID,
    channel VARCHAR(10) NOT NULL CHECK (channel IN ('LINK', 'EMAIL', 'PHONE')),
    issued_by UUID NOT NULL,
    issued_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    state VARCHAR(12) NOT NULL CHECK (state IN ('PENDING', 'ACCEPTED', 'DECLINED', 'REVOKED')),
    acted_by UUID,
    acted_at TIMESTAMP WITH TIME ZONE,
    CHECK ((channel = 'LINK' AND target_user_id IS NULL) OR (channel <> 'LINK' AND target_user_id IS NOT NULL))
);
CREATE INDEX IF NOT EXISTS invitations_by_group ON group_invitations(group_id);
