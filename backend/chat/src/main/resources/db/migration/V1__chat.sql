CREATE TABLE directs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    a text NOT NULL, b text NOT NULL,
    UNIQUE (a,b), CHECK (a < b)
);
CREATE INDEX direct_peer ON directs(b);
CREATE VIEW participants AS
    SELECT m.gid room, m.uid FROM public.members m
    JOIN public.circles c ON c.id=m.gid AND NOT c.disabled
    UNION ALL SELECT id,a FROM directs
    UNION ALL SELECT id,b FROM directs;

CREATE TABLE messages (
    id bigserial PRIMARY KEY,
    room uuid NOT NULL,
    sender text NOT NULL,
    body text NOT NULL CHECK (length(body)<=2000),
    sent_at timestamptz NOT NULL DEFAULT now(),
    filename text, mime text, content bytea,
    CHECK (length(body)>0 OR content IS NOT NULL),
    CHECK (octet_length(content)<=8388608)
);
CREATE INDEX message_history ON messages(room,id DESC);
-- Leave the original table intact for rollback. All new writes go to chat.
INSERT INTO messages(id,room,sender,body,sent_at)
    SELECT id,gid,sender,body,sent_at FROM public.group_messages;
SELECT setval('messages_id_seq',coalesce(max(id),0)+1,false) FROM messages;

CREATE TABLE receipts (
    message bigint REFERENCES messages ON DELETE CASCADE,
    recipient text NOT NULL,
    delivered_at timestamptz,
    read_at timestamptz,
    PRIMARY KEY(message,recipient)
);
CREATE INDEX unread ON receipts(recipient,message) WHERE read_at IS NULL;
CREATE VIEW timeline AS
    SELECT m.id,m.room,m.sender,p.name,m.body,m.sent_at,m.filename,m.mime,
           octet_length(m.content) AS bytes,
           (SELECT count(*) FROM receipts WHERE message=m.id) AS recipients,
           (SELECT count(delivered_at) FROM receipts WHERE message=m.id) AS delivered,
           (SELECT count(read_at) FROM receipts WHERE message=m.id) AS seen
    FROM messages m JOIN public.profiles p ON p.uid=m.sender;
