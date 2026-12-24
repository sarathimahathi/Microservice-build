-- Open Query Tool on circleup_events, then run these read-only queries.
SELECT e.title, e.cancelled, b.id AS message_id, b.event_id, b.due_at,
       CASE WHEN b.published_at IS NOT NULL THEN 'PUBLISHED'
            WHEN b.suppressed_at IS NOT NULL THEN 'SUPPRESSED'
            WHEN b.last_error IS NOT NULL THEN 'RETRY'
            ELSE 'QUEUED' END AS state,
       b.attempts, b.last_error, b.suppression_reason, b.published_at,
       b.kafka_topic, b.kafka_partition, b.kafka_offset, b.payload
FROM event_outbox b JOIN events e ON e.id=b.event_id
WHERE b.kind='ReminderDue'
ORDER BY b.created_at DESC LIMIT 50;

SELECT e.title, r.due_at, r.queued_at, e.starts_at, e.cancelled
FROM event_reminders r JOIN events e ON e.id=r.event_id
ORDER BY r.due_at DESC LIMIT 50;
