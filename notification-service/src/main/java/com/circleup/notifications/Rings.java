package com.circleup.notifications;

import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

record RingSignal(String type,String callId,String state,Instant expiresAt) {}
record RingArrival(String recipient,RingSignal signal) {}

@Service
class Rings {
    private final JdbcTemplate db;
    private final Inbox inbox;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    private final boolean push;
    Rings(JdbcTemplate db,Inbox inbox,TransactionTemplate tx,ApplicationEventPublisher events,
          @Value("${app.fcm}") boolean push) {
        this.db=db; this.inbox=inbox; this.tx=tx; this.events=events; this.push=push;
    }

    // Called within DomainEvents.accept. The per-recipient row serializes terminal events
    // and blocks delayed starts even when a cancellation was delivered first.
    Receipt apply(DomainEvent e) {
        String user=e.recipient(), id=e.callId();
        boolean start=e.type()==EventKind.CALL_RINGING;
        if(start && (e.expiresAt()==null || e.expiresAt().isAfter(Instant.now().plusSeconds(120))))
            throw new IllegalArgumentException("Supply an absolute ring deadline within 120 seconds");
        if(db.update("INSERT INTO ring_events(recipient,event_id) VALUES(?,?) ON CONFLICT DO NOTHING",
                user,e.eventId())==0) return new Receipt("DUPLICATE",null);
        db.update("INSERT INTO call_rings(recipient,call_id,state) VALUES(?,?,'NEW') ON CONFLICT DO NOTHING",user,id);
        String previous=lock(user,id);
        if(!previous.equals("NEW") && !previous.equals("RINGING"))
            return new Receipt("IGNORED",null);
        if(start) {
            if(previous.equals("RINGING")) return new Receipt("DUPLICATE",null);
            if(!inbox.preference(user,Category.CALL).active()) return save(user,id,"MUTED",null,false);
            if(!e.expiresAt().isAfter(Instant.now())) return save(user,id,"EXPIRED",null,false);
            return save(user,id,"RINGING",e.expiresAt(),true);
        }
        return save(user,id,e.type().name().substring(5),null,previous.equals("RINGING"));
    }

    private String lock(String user,String id) {
        return db.queryForObject("SELECT state FROM call_rings WHERE recipient=? AND call_id=? FOR UPDATE",
            String.class,user,id);
    }

    private Receipt save(String user,String id,String state,Instant until,boolean publish) {
        boolean start=state.equals("RINGING");
        db.update("UPDATE call_rings SET state=?,expires_at=?,changed_at=CURRENT_TIMESTAMP WHERE recipient=? AND call_id=?",
            state,until==null?null:until.atOffset(ZoneOffset.UTC),user,id);
        if(publish) {
            var signal=new RingSignal(start?"RING_START":"RING_STOP",id,state,until);
            events.publishEvent(new RingArrival(user,signal));
            if(!start) db.update("UPDATE ring_push SET status='CANCELLED' WHERE recipient=? AND call_id=? AND status='READY'",user,id);
            if(push && (!start || inbox.preference(user,Category.CALL).pushEnabled())) {
                for(String token:db.queryForList("SELECT token FROM devices WHERE recipient=? FOR UPDATE",String.class,user))
                    db.update("INSERT INTO ring_push(id,recipient,call_id,token,signal) VALUES(?,?,?,?,?)",
                        UUID.randomUUID(),user,id,token,state);
            }
        }
        UUID notice=null;
        if(state.equals("MISSED") || state.equals("EXPIRED")) {
            Receipt result=inbox.accept(new Message("missed:"+id,user,Category.CALL,"Missed call","You missed a call"));
            notice=result.id();
        }
        return new Receipt(state,notice);
    }

    List<RingSignal> active(String user) {
        if(!inbox.preference(user,Category.CALL).active()) return List.of();
        return db.query("SELECT call_id,expires_at FROM call_rings WHERE recipient=? AND state='RINGING' AND expires_at>CURRENT_TIMESTAMP",
            (rs,i)->new RingSignal("RING_START",rs.getString(1),"RINGING",rs.getTimestamp(2).toInstant()),user);
    }

    @Scheduled(fixedDelay=1000)
    void expire() {
        var due=db.query("SELECT recipient,call_id FROM call_rings WHERE state='RINGING' AND expires_at<=CURRENT_TIMESTAMP ORDER BY expires_at LIMIT 100",
            (rs,i)->new String[]{rs.getString(1),rs.getString(2)});
        for(var key:due) tx.executeWithoutResult(status->{
            if(lock(key[0],key[1]).equals("RINGING")) save(key[0],key[1],"EXPIRED",null,true);
        });
    }
}
