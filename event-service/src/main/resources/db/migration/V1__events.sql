CREATE TABLE events (
    id uuid PRIMARY KEY,
    group_id text NOT NULL,
    organizer text NOT NULL,
    title text NOT NULL,
    description text,
    venue text,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    capacity integer NOT NULL CHECK (capacity > 0),
    cancelled boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (ends_at > starts_at)
);
CREATE INDEX group_calendar ON events(group_id, starts_at);
CREATE TABLE event_participants (
    event_id uuid REFERENCES events(id),
    user_id text NOT NULL,
    response text NOT NULL CHECK (response IN ('GOING','MAYBE','NOT_GOING')),
    responded_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(event_id,user_id)
);
CREATE TABLE event_reminders (
    event_id uuid PRIMARY KEY REFERENCES events(id),
    due_at timestamptz NOT NULL,
    queued_at timestamptz
);
CREATE INDEX due_reminders ON event_reminders(due_at) WHERE queued_at IS NULL;
CREATE TABLE event_outbox (
    id uuid PRIMARY KEY,
    event_id uuid NOT NULL REFERENCES events(id),
    kind text NOT NULL,
    payload jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    published_at timestamptz
);
CREATE INDEX pending_messages ON event_outbox(created_at) WHERE published_at IS NULL;
