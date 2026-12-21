CREATE TABLE IF NOT EXISTS call_rooms (
  id UUID PRIMARY KEY,
  group_id BIGINT NOT NULL CHECK (group_id > 0),
  host_id BIGINT NOT NULL CHECK (host_id > 0),
  kind TEXT NOT NULL CHECK (kind IN ('VIDEO','AUDIO')),
  started_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  ended_at TIMESTAMPTZ
);
CREATE UNIQUE INDEX IF NOT EXISTS one_active_per_group ON call_rooms(group_id) WHERE ended_at IS NULL;
CREATE INDEX IF NOT EXISTS call_history ON call_rooms(group_id, started_at DESC);
CREATE TABLE IF NOT EXISTS call_sessions (
  session_id BIGSERIAL PRIMARY KEY,
  call_id UUID NOT NULL REFERENCES call_rooms(id),
  user_id BIGINT NOT NULL CHECK (user_id > 0),
  muted BOOLEAN NOT NULL DEFAULT false,
  joined_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  left_at TIMESTAMPTZ,
  media_seen TIMESTAMPTZ
);
CREATE UNIQUE INDEX IF NOT EXISTS one_active_session ON call_sessions(call_id,user_id) WHERE left_at IS NULL;
CREATE INDEX IF NOT EXISTS call_session_history ON call_sessions(call_id);

ALTER TABLE call_sessions ADD COLUMN IF NOT EXISTS presence_seen TIMESTAMPTZ;
-- Upgrade old sessions without deleting history. Stop calls before upgrading.
UPDATE call_sessions s SET left_at=r.ended_at FROM call_rooms r
WHERE s.call_id=r.id AND s.left_at IS NULL AND r.ended_at IS NOT NULL;
WITH ranked AS (
  SELECT session_id, row_number() OVER (
    PARTITION BY user_id ORDER BY coalesce(media_seen,presence_seen,joined_at) DESC, session_id DESC
  ) AS position_in_calls
  FROM call_sessions WHERE left_at IS NULL
)
UPDATE call_sessions s SET left_at=now() FROM ranked r
WHERE r.session_id=s.session_id AND r.position_in_calls>1 AND s.left_at IS NULL;
UPDATE call_rooms r SET ended_at=now() WHERE r.ended_at IS NULL
AND NOT EXISTS(SELECT 1 FROM call_sessions s WHERE s.call_id=r.id AND s.left_at IS NULL);
CREATE UNIQUE INDEX IF NOT EXISTS one_open_call_per_user ON call_sessions(user_id) WHERE left_at IS NULL;

-- Standalone demo directory. These tables are independent of the team's shared services.
CREATE TABLE IF NOT EXISTS demo_guests (
  id BIGSERIAL PRIMARY KEY,
  display_name VARCHAR(48) NOT NULL,
  session_key UUID UNIQUE NOT NULL,
  expires_at TIMESTAMPTZ NOT NULL DEFAULT now()+interval '24 hours'
);
CREATE TABLE IF NOT EXISTS demo_groups (
  id BIGSERIAL PRIMARY KEY,
  title VARCHAR(64) NOT NULL,
  invite UUID UNIQUE NOT NULL
);
CREATE TABLE IF NOT EXISTS demo_members (
  group_id BIGINT REFERENCES demo_groups(id),
  guest_id BIGINT REFERENCES demo_guests(id),
  PRIMARY KEY(group_id,guest_id)
);

CREATE TABLE IF NOT EXISTS circle_accounts (
  member_id BIGINT PRIMARY KEY REFERENCES demo_guests(id),
  username TEXT UNIQUE NOT NULL,
  salt BYTEA NOT NULL, verifier BYTEA NOT NULL
);
CREATE TABLE IF NOT EXISTS circle_sessions (
  token UUID PRIMARY KEY,
  member_id BIGINT REFERENCES circle_accounts(member_id) NOT NULL,
  expires_at TIMESTAMPTZ NOT NULL DEFAULT now()+interval '7 days'
);
