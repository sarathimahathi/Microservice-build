CREATE TABLE devices (
    id uuid PRIMARY KEY,
    uid text NOT NULL REFERENCES identities(uid),
    active_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX active_devices ON devices(uid, active_at);
CREATE TABLE prekeys (
    id uuid PRIMARY KEY,
    device uuid NOT NULL REFERENCES devices(id),
    public_key text NOT NULL,
    signature text NOT NULL,
    expires bigint NOT NULL,
    claimed_by text,
    room uuid,
    claimed_at timestamptz,
    spent boolean NOT NULL DEFAULT false
);
CREATE INDEX available_keys ON prekeys(device, expires) WHERE claimed_at IS NULL;
