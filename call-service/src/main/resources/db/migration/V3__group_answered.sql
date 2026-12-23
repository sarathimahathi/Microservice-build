UPDATE call_rooms r SET answered_at = (
 SELECT min(s.joined_at) FROM call_sessions s
 WHERE s.call_id=r.id AND s.user_id<>r.host_id AND NOT s.pending
) WHERE r.recipient_id IS NULL AND r.answered_at IS NULL;
