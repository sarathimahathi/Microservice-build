CREATE TABLE identities (
  uid text PRIMARY KEY,
  public_key text NOT NULL,
  protected_key text NOT NULL
);

ALTER TABLE messages DROP CONSTRAINT messages_body_check;
ALTER TABLE messages ADD COLUMN encrypted boolean NOT NULL DEFAULT false;
ALTER TABLE messages ALTER COLUMN encrypted SET DEFAULT true;
ALTER TABLE messages ADD CONSTRAINT message_body_limit CHECK(length(body)<=131072);
ALTER TABLE messages DROP CONSTRAINT messages_content_check;
ALTER TABLE messages ADD CONSTRAINT media_limit CHECK(octet_length(content)<=8650752);
CREATE OR REPLACE VIEW timeline AS
  SELECT m.id,m.room,m.sender,p.name,m.body,m.sent_at,m.filename,m.mime,
         octet_length(m.content) AS bytes,
         (SELECT count(*) FROM receipts WHERE message=m.id) AS recipients,
         (SELECT count(delivered_at) FROM receipts WHERE message=m.id) AS delivered,
         (SELECT count(read_at) FROM receipts WHERE message=m.id) AS seen,
         m.encrypted
  FROM messages m JOIN public.profiles p ON p.uid=m.sender;
