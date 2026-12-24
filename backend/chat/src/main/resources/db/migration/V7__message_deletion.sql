ALTER TABLE messages ADD COLUMN deleted boolean NOT NULL DEFAULT false;
CREATE INDEX deleted_messages ON messages(room,id) WHERE deleted;
CREATE TABLE hidden_messages (
    uid text NOT NULL,
    message bigint NOT NULL REFERENCES messages ON DELETE CASCADE,
    PRIMARY KEY(uid,message)
);
CREATE OR REPLACE VIEW timeline AS
  SELECT m.id,m.room,m.sender,p.name,m.body,m.sent_at,m.filename,m.mime,
         octet_length(m.content) AS bytes,
         (SELECT count(*) FROM receipts WHERE message=m.id) AS recipients,
         (SELECT count(delivered_at) FROM receipts WHERE message=m.id) AS delivered,
         (SELECT count(read_at) FROM receipts WHERE message=m.id) AS seen,
         m.encrypted,m.deleted
  FROM messages m JOIN public.profiles p ON p.uid=m.sender;
