ALTER TABLE messages ADD COLUMN history_hash text;
UPDATE messages SET history_hash=encode(sha256(convert_to(body,'UTF8')),'hex')
WHERE body LIKE 'cu2:%';
CREATE UNIQUE INDEX message_history_hash ON messages(history_hash);

CREATE TABLE history_backups (
    uid text NOT NULL REFERENCES identities(uid) ON DELETE CASCADE,
    hash text NOT NULL REFERENCES messages(history_hash) ON DELETE CASCADE,
    envelope text NOT NULL CHECK(length(envelope) BETWEEN 40 AND 1024),
    PRIMARY KEY(uid,hash)
);
