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
