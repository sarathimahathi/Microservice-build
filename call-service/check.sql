-- Run in pgAdmin Query Tool in the circleup_calls database.
SELECT id, group_id, host_id, recipient_id, answered_at, outcome, kind, started_at, ended_at,
       ended_at IS NULL AS active, COALESCE(ended_at, now()) - started_at AS duration
FROM call_rooms ORDER BY started_at DESC LIMIT 25;

SELECT s.session_id, r.group_id, s.call_id, s.user_id, s.muted, s.pending, s.disconnected_at, s.joined_at,
       s.media_seen AS last_media_heartbeat, s.left_at
FROM call_sessions s JOIN call_rooms r ON r.id = s.call_id
ORDER BY s.joined_at DESC LIMIT 50;

SELECT g.id AS group_id, g.title, u.id AS guest_id, u.display_name, u.expires_at
FROM demo_groups g JOIN demo_members m ON m.group_id=g.id
JOIN demo_guests u ON u.id=m.guest_id ORDER BY g.id DESC, u.id;
SELECT * FROM call_events ORDER BY event_id DESC LIMIT 30;
