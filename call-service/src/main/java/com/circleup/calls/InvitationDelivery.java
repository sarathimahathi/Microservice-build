package com.circleup.calls;

import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="chat.url")
class InvitationDelivery {
    private final JdbcTemplate db;
    private final KafkaTemplate<String,String> kafka;
    InvitationDelivery(JdbcTemplate db,KafkaTemplate<String,String> kafka) {
        this.db=db;
        this.kafka=kafka;
    }

    // Group calls use the calendar. Private chats have no calendar.
    @Scheduled(fixedDelay=1000)
    void remind() throws Exception {
        var batch=db.queryForList("""
            SELECT d.link_id,l.starts_at>now() AS upcoming,
              jsonb_build_object('messageId','direct-reminder-'||d.link_id,'version',1,
                'type','ReminderDue','attendeeIds',d.recipients,'startsAt',l.starts_at,
                'title',CASE l.kind WHEN 'VIDEO' THEN 'Video call' ELSE 'Voice call' END)::text AS payload
            FROM direct_reminders d JOIN meeting_links l ON l.id=d.link_id
            WHERE d.due_at<=now() ORDER BY d.due_at DESC LIMIT 100
            """);
        for(var item:batch) {
            if(Boolean.TRUE.equals(item.get("upcoming")))
                kafka.send("circleup.events.reminder-due.v1",item.get("link_id").toString(),
                    item.get("payload").toString()).get(8,TimeUnit.SECONDS);
            db.update("DELETE FROM direct_reminders WHERE link_id=?",item.get("link_id"));
        }
    }

    // Retry until broker acknowledgement. Notification deduplicates by recipient and eventId.
    @Scheduled(fixedDelay=750)
    void deliver() throws Exception {
        var batch=db.queryForList("""
            WITH pending AS (
                SELECT i.*,r.started_at,CASE
                  WHEN r.answered_at IS NOT NULL THEN 'CALL_ANSWERED'
                  WHEN r.outcome='DECLINED' THEN 'CALL_REJECTED'
                  WHEN r.outcome='MISSED' THEN 'CALL_MISSED'
                  WHEN r.ended_at IS NOT NULL THEN 'CALL_CANCELLED'
                  ELSE 'CALL_RINGING' END AS state
                FROM call_invites i JOIN call_rooms r ON r.id=i.call_id
                WHERE sent IS NULL OR sent='CALL_RINGING'
            )
            SELECT *,jsonb_build_object('eventId',call_id::text||':'||state,'recipient',recipient,
                'type',state,'callId',call_id,'expiresAt',started_at+interval '45 seconds')::text AS payload
            FROM pending WHERE sent IS DISTINCT FROM state ORDER BY started_at LIMIT 100
            """);
        for(var item:batch) {
            kafka.send("circleup.call.v1",item.get("recipient").toString(),item.get("payload").toString())
                .get(8,TimeUnit.SECONDS);
            db.update("UPDATE call_invites SET sent=? WHERE call_id=? AND recipient=?",
                item.get("state"),item.get("call_id"),item.get("recipient"));
        }
    }
}
