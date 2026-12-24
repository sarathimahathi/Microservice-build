ALTER TABLE event_outbox
    ADD COLUMN due_at timestamptz,
    ADD COLUMN attempts integer NOT NULL DEFAULT 0,
    ADD COLUMN next_attempt_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN last_error text,
    ADD COLUMN kafka_topic text,
    ADD COLUMN kafka_partition integer,
    ADD COLUMN kafka_offset bigint,
    ADD COLUMN suppressed_at timestamptz,
    ADD COLUMN suppression_reason text;

-- V2 stored anonymous local queue entries without a due time. Requeue only
-- existing, valid schedules. Old rows stay in the database as local history.
UPDATE event_outbox SET suppressed_at=now(),suppression_reason='V2 local queue'
WHERE kind='EventReminder' AND published_at IS NULL;
UPDATE event_reminders r SET queued_at=NULL
FROM events e WHERE e.id=r.event_id AND NOT e.cancelled AND e.starts_at>now()
AND r.queued_at IS NOT NULL AND NOT EXISTS (
 SELECT 1 FROM event_outbox o WHERE o.event_id=e.id AND o.kind='EventReminder' AND o.published_at IS NOT NULL);
CREATE INDEX reminder_dispatch ON event_outbox(next_attempt_at,created_at)
WHERE kind='ReminderDue' AND published_at IS NULL AND suppressed_at IS NULL;
CREATE UNIQUE INDEX one_live_delivery ON event_outbox(event_id,due_at)
WHERE kind='ReminderDue' AND suppressed_at IS NULL AND published_at IS NULL;

CREATE FUNCTION suppress_removed_reminder() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE event_outbox SET suppressed_at=clock_timestamp(),suppression_reason='Removed or cancelled'
    WHERE event_id=OLD.event_id AND kind='ReminderDue' AND due_at=OLD.due_at
      AND published_at IS NULL AND suppressed_at IS NULL;
    RETURN OLD;
END;
$$;
CREATE TRIGGER removed_schedule AFTER DELETE ON event_reminders
FOR EACH ROW EXECUTE FUNCTION suppress_removed_reminder();
