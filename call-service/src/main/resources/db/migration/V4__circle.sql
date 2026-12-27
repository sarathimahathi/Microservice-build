ALTER TABLE demo_guests ADD COLUMN subject text UNIQUE;
ALTER TABLE demo_groups ADD COLUMN room uuid UNIQUE;

CREATE TABLE call_invites (
    call_id uuid REFERENCES call_rooms(id),
    recipient text NOT NULL,
    sent text,
    PRIMARY KEY(call_id,recipient)
);
CREATE INDEX waiting_invites ON call_invites(call_id) WHERE sent IS NULL OR sent='CALL_RINGING';
