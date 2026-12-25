package com.circleup.notifications;

import java.time.*;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

interface RingSender {
    int send(String token,RingSignal signal) throws Exception;
}

@Component
@ConditionalOnProperty(name="app.fcm",havingValue="true")
class RingWorker {
    private final JdbcTemplate db;
    private final Inbox inbox;
    private final RingSender sender;
    RingWorker(JdbcTemplate db,Inbox inbox,RingSender sender) {
        this.db=db; this.inbox=inbox; this.sender=sender;
    }
    record Job(String user,String token,String signal,int attempts,String callId,String current,Instant expiry) {}

    @Scheduled(fixedDelay=400)
    void deliver() {
        for(UUID id:db.queryForList("SELECT id FROM ring_push WHERE status='READY' AND due<=CURRENT_TIMESTAMP ORDER BY due LIMIT 25",UUID.class)) {
            if(db.update("UPDATE ring_push SET attempts=attempts+1,due=? WHERE id=? AND status='READY' AND due<=CURRENT_TIMESTAMP",
                    OffsetDateTime.now().plusSeconds(30),id)==0) continue;
            var items=db.query("""
                SELECT p.recipient,p.token,p.signal,p.attempts,p.call_id,r.state,r.expires_at
                FROM ring_push p JOIN devices v ON p.token=v.token AND p.recipient=v.recipient
                JOIN call_rings r ON r.call_id=p.call_id AND r.recipient=p.recipient
                WHERE p.id=? AND p.status='READY'
                """,(rs,i)->new Job(rs.getString(1),rs.getString(2),rs.getString(3),rs.getInt(4),rs.getString(5),
                    rs.getString(6),rs.getTimestamp(7)==null?null:rs.getTimestamp(7).toInstant()),id);
            if(items.isEmpty()) continue;
            Job j=items.getFirst();
            String status="CANCELLED";
            boolean start=j.signal().equals("RINGING");
            var pref=inbox.preference(j.user(),Category.CALL);
            if(j.current().equals(j.signal()) && (!start || (j.expiry().isAfter(Instant.now()) && pref.active() && pref.pushEnabled()))) {
                int code;
                try { code=sender.send(j.token(),new RingSignal(start?"RING_START":"RING_STOP",j.callId(),j.signal(),j.expiry())); }
                catch(InterruptedException ex) { Thread.currentThread().interrupt(); return; }
                catch(Exception ex) { code=503; }
                if(code>=200 && code<300) status="SENT";
                else if(code==410) status="CANCELLED";
                else if(code==400 || code==404 || j.attempts()>=4) status="FAILED";
                else status="READY";
            }
            db.update("UPDATE ring_push SET status=?,due=? WHERE id=? AND status='READY' AND attempts=?",
                status,OffsetDateTime.now().plusSeconds(1L<<Math.min(j.attempts(),5)),id,j.attempts());
        }
    }
}
