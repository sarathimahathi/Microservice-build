ALTER TABLE call_rooms ADD COLUMN recipient_id bigint CHECK(recipient_id>0 AND recipient_id<>host_id),
  ADD COLUMN answered_at timestamptz, ADD COLUMN outcome text;
DROP INDEX one_active_per_group;
CREATE UNIQUE INDEX one_active_per_group ON call_rooms(group_id)
  WHERE ended_at IS NULL AND recipient_id IS NULL;
ALTER TABLE call_sessions ADD COLUMN pending boolean NOT NULL DEFAULT false,
  ADD COLUMN media_sid text, ADD COLUMN disconnected_at timestamptz,
  ADD COLUMN webhook_at bigint NOT NULL DEFAULT 0;

CREATE TABLE call_policy (
  group_id bigint PRIMARY KEY REFERENCES demo_groups(id),
  enabled boolean NOT NULL DEFAULT true,
  allow_direct boolean NOT NULL DEFAULT true,
  participant_limit integer NOT NULL DEFAULT 15 CHECK(participant_limit BETWEEN 2 AND 15)
);

CREATE TABLE call_events (
  event_id bigserial PRIMARY KEY,
  call_id uuid NOT NULL,
  event_type text NOT NULL,
  occurred_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  payload jsonb NOT NULL,
  UNIQUE(call_id,event_type)
);
CREATE TABLE livekit_receipts(event_id text PRIMARY KEY, received_at timestamptz DEFAULT now());
