ALTER TABLE call_rooms ADD COLUMN restricted boolean NOT NULL DEFAULT false;
CREATE TABLE meeting_links (
    id uuid PRIMARY KEY,
    room uuid NOT NULL,
    kind text NOT NULL CHECK(kind IN ('AUDIO','VIDEO')),
    starts_at timestamptz,
    expires_at timestamptz NOT NULL,
    call_id uuid REFERENCES call_rooms(id)
);
