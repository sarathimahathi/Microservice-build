CREATE TABLE local_users (id text PRIMARY KEY);
CREATE TABLE local_groups (id text PRIMARY KEY, owner_id text NOT NULL REFERENCES local_users);
CREATE TABLE members (
    group_id text REFERENCES local_groups, user_id text REFERENCES local_users,
    PRIMARY KEY(group_id,user_id)
);
INSERT INTO local_users VALUES ('sasmitha'),('sarathi'),('padmanaban');
INSERT INTO local_groups VALUES ('temple-trip','sasmitha'),('weekend','sarathi');
INSERT INTO members VALUES ('temple-trip','sasmitha'),('temple-trip','sarathi'),
 ('temple-trip','padmanaban'),('weekend','sarathi');
INSERT INTO local_users SELECT organizer FROM events UNION SELECT user_id FROM event_participants ON CONFLICT DO NOTHING;
INSERT INTO local_groups SELECT DISTINCT ON (group_id) group_id,organizer FROM events ORDER BY group_id,created_at ON CONFLICT DO NOTHING;
INSERT INTO members SELECT group_id,organizer FROM events UNION SELECT group_id,user_id FROM events JOIN event_participants ON id=event_id ON CONFLICT DO NOTHING;

ALTER TABLE events ADD COLUMN deadline timestamptz CHECK(deadline <= starts_at),
 ADD COLUMN cancellation_reason text, ADD COLUMN series_id uuid, ADD COLUMN occurrence int,
 ADD COLUMN frequency text;
ALTER TABLE event_reminders DROP CONSTRAINT event_reminders_pkey,
 ADD PRIMARY KEY(event_id,due_at);
ALTER TABLE event_participants DROP CONSTRAINT event_participants_response_check,
 ADD CHECK(response IN ('GOING','MAYBE','NOT_GOING','WAITLISTED'));
CREATE SEQUENCE line_number;
ALTER TABLE event_participants ADD COLUMN ticket bigint;
CREATE INDEX queue_order ON event_participants(event_id,ticket) WHERE response='WAITLISTED';
CREATE TABLE event_history (
 revision bigserial PRIMARY KEY, event_id uuid REFERENCES events, action text NOT NULL,
 actor text NOT NULL, snapshot jsonb NOT NULL, changed_at timestamptz DEFAULT clock_timestamp()
);
INSERT INTO event_history(event_id,action,actor,snapshot)
 SELECT id,'Imported',organizer,to_jsonb(e) FROM events e;
CREATE INDEX revisions ON event_history(event_id,revision);
