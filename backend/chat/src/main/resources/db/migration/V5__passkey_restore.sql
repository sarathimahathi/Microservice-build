CREATE TABLE restore_passkeys (
    uid text NOT NULL REFERENCES identities(uid) ON DELETE CASCADE,
    credential text NOT NULL,
    envelope text NOT NULL,
    signature text NOT NULL,
    PRIMARY KEY(uid, credential)
);
