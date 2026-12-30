\set ON_ERROR_STOP on
\getenv secret PUSH_PASSWORD
BEGIN;
SET LOCAL lock_timeout='4s';
SELECT format('CREATE ROLE loopzyy_push LOGIN PASSWORD %L', :'secret')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='loopzyy_push') \gexec
CREATE SCHEMA IF NOT EXISTS webpush;
SELECT format('GRANT CONNECT ON DATABASE %I TO loopzyy_push',current_database()) \gexec
REVOKE ALL ON SCHEMA webpush FROM PUBLIC;
GRANT USAGE ON SCHEMA webpush TO loopzyy_push;
\if :{?calls}
CREATE OR REPLACE VIEW webpush.ringing AS
 SELECT c.id, c.kind, g.room FROM public.call_rooms c
 JOIN public.demo_groups g ON g.id=c.group_id
 WHERE c.ended_at IS NULL AND c.answered_at IS NULL
   AND c.started_at > now()-interval '45 seconds';
GRANT SELECT ON webpush.ringing TO loopzyy_push;
COMMIT;
\quit
\endif
CREATE TABLE IF NOT EXISTS webpush.queue (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 uid text NOT NULL, kind text NOT NULL, ref text NOT NULL,
 room uuid, due timestamptz NOT NULL DEFAULT now(), expires timestamptz NOT NULL DEFAULT now()+interval '1 hour',
 attempts int NOT NULL DEFAULT 0
);
GRANT SELECT, UPDATE, DELETE ON webpush.queue TO loopzyy_push;
\if :chat
CREATE TABLE IF NOT EXISTS webpush.devices (
 endpoint text PRIMARY KEY, uid text NOT NULL, keys jsonb NOT NULL, muted uuid[] NOT NULL,
 updated timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS device_owner ON webpush.devices(uid);
ALTER TABLE webpush.devices ADD COLUMN IF NOT EXISTS alert_kind text;
ALTER TABLE webpush.devices ADD COLUMN IF NOT EXISTS alert_until timestamptz;
CREATE TABLE IF NOT EXISTS webpush.identity (singleton boolean PRIMARY KEY CHECK(singleton), pair jsonb NOT NULL);
GRANT SELECT,INSERT ON webpush.identity TO loopzyy_push;
GRANT SELECT,INSERT,UPDATE,DELETE ON webpush.devices TO loopzyy_push;
CREATE OR REPLACE FUNCTION webpush.chat_arrival() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
BEGIN
 IF EXISTS (SELECT FROM webpush.devices WHERE uid=NEW.recipient) THEN
   INSERT INTO webpush.queue(uid,kind,ref,room,due)
   SELECT NEW.recipient,'chat',NEW.message,room,now()+interval '2 seconds'
   FROM chat.messages WHERE id=NEW.message AND sender<>NEW.recipient;
 END IF;
 RETURN NEW;
END $$;
CREATE OR REPLACE TRIGGER webpush_chat AFTER INSERT ON chat.receipts
FOR EACH ROW EXECUTE FUNCTION webpush.chat_arrival();
CREATE OR REPLACE FUNCTION webpush.clear_chat() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
BEGIN
 DELETE FROM webpush.queue WHERE uid=NEW.recipient AND ref=NEW.message::text;
 RETURN NEW;
END $$;
CREATE OR REPLACE TRIGGER webpush_read AFTER UPDATE OF read_at ON chat.receipts
FOR EACH ROW WHEN (NEW.read_at IS NOT NULL) EXECUTE FUNCTION webpush.clear_chat();
\else
ALTER TABLE webpush.queue ADD COLUMN IF NOT EXISTS starts_at timestamptz;
CREATE OR REPLACE FUNCTION webpush.notice_arrival() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE category_name text; meeting_start timestamptz;
BEGIN
 IF TG_TABLE_NAME='call_rings' THEN
   DELETE FROM webpush.queue WHERE uid=NEW.recipient AND ref=NEW.call_id AND kind='ring';
   IF NEW.state <> 'RINGING' OR NEW.expires_at IS NULL THEN RETURN NEW; END IF;
   category_name := 'CALL';
 ELSE
   category_name := NEW.category;
 END IF;
 IF EXISTS(SELECT FROM public.preferences WHERE recipient=NEW.recipient AND category=category_name
    AND (NOT enabled OR NOT push_enabled OR muted_until>now())) THEN RETURN NEW; END IF;
 IF TG_TABLE_NAME='call_rings' THEN
   INSERT INTO webpush.queue(uid,kind,ref,expires) VALUES(NEW.recipient,'ring',NEW.call_id,NEW.expires_at);
 ELSIF NEW.category='EVENT' AND NEW.title='Event reminder'
   AND (NEW.event_id LIKE 'meeting:%' OR NEW.event_id LIKE 'direct-reminder-%')
   AND NEW.body ~ '^(Voice|Video) call starts at ' THEN
   BEGIN
     meeting_start := split_part(NEW.body,' starts at ',2)::timestamptz;
   EXCEPTION WHEN invalid_datetime_format OR datetime_field_overflow THEN
     INSERT INTO webpush.queue(uid,kind,ref) VALUES(NEW.recipient,'notice',NEW.id);
     RETURN NEW;
   END;
   INSERT INTO webpush.queue(uid,kind,ref,starts_at,expires)
     VALUES(NEW.recipient,CASE WHEN NEW.body LIKE 'Video%' THEN 'scheduled-video' ELSE 'scheduled-voice' END,
            NEW.id,meeting_start,least(now()+interval '1 hour',meeting_start+interval '5 minutes'));
 ELSE
   INSERT INTO webpush.queue(uid,kind,ref) VALUES(NEW.recipient,'notice',NEW.id);
 END IF;
 RETURN NEW;
END $$;
CREATE OR REPLACE TRIGGER webpush_notice AFTER INSERT ON public.inbox
FOR EACH ROW EXECUTE FUNCTION webpush.notice_arrival();
CREATE OR REPLACE TRIGGER webpush_ring AFTER INSERT OR UPDATE ON public.call_rings
FOR EACH ROW EXECUTE FUNCTION webpush.notice_arrival();
\endif
COMMIT;
