package com.circleup.notifications;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.auth.oauth2.GoogleCredentials;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

interface Sender {
    int send(String token, Notice notice) throws Exception;
}

@Component
@ConditionalOnProperty(name="app.fcm",havingValue="true")
class Firebase implements Sender, RingSender {
    private final GoogleCredentials credentials;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json;
    private final URI endpoint;

    Firebase(ObjectMapper json, @Value("${FCM_PROJECT_ID}") String project) throws IOException {
        this.json=json;
        if (!project.matches("[a-z0-9-]+")) throw new IllegalArgumentException("Invalid Firebase project");
        endpoint=URI.create("https://fcm.googleapis.com/v1/projects/"+project+"/messages:send");
        credentials=GoogleCredentials.getApplicationDefault()
            .createScoped(List.of("https://www.googleapis.com/auth/firebase.messaging"));
    }

    public int send(String token, Notice n) throws Exception {

        var message=Map.of("token",token,"notification",Map.of("title",n.title(),"body",n.body()),
            "data",Map.of("notificationId",n.id().toString(),"category",n.category().name()));
        return post(message,null);
    }

    public int send(String token,RingSignal signal) throws Exception {
        return post(ringMessage(token,signal),signal.expiresAt());
    }

    // Do not let an offline phone play an old ring. Clients must also enforce expiresAt.
    static Map<String,Object> ringMessage(String token,RingSignal signal) {
        var data=new java.util.HashMap<String,String>();
        data.put("type",signal.type());
        data.put("callId",signal.callId());
        data.put("state",signal.state());
        if(signal.expiresAt()!=null) data.put("expiresAt",signal.expiresAt().toString());
        return Map.of("token",token,"data",data,
            "android",Map.of("priority","HIGH","ttl","0s"),
            "webpush",Map.of("headers",Map.of("TTL","0","Urgency","high")),
            "apns",Map.of("headers",Map.of("apns-expiration","0","apns-priority","5","apns-push-type","background"),
                          "payload",Map.of("aps",Map.of("content-available",1))));
    }

    private int post(Object message,Instant deadline) throws Exception {
        credentials.refreshIfExpired();
        if(deadline!=null && !deadline.isAfter(Instant.now())) return 410;
        var request=HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10))
            .header("Authorization","Bearer "+credentials.getAccessToken().getTokenValue())
            .header("Content-Type","application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("message",message)))).build();
        return client.send(request,HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}

@Component
@ConditionalOnProperty(name="app.fcm",havingValue="true")
class Push {
    private final Inbox inbox;
    private final JdbcTemplate db;
    private final Sender sender;
    Push(Inbox inbox, Sender sender) { this.inbox=inbox; this.db=inbox.jdbc(); this.sender=sender; }

    // A conditional update leases one delivery. Crashes leave it eligible again after two minutes.
    @Scheduled(fixedDelay=1500)
    void drain() {
        for (UUID id:db.queryForList("""
            SELECT id FROM deliveries WHERE state='READY' AND due<=CURRENT_TIMESTAMP
            ORDER BY due LIMIT 25
            """,UUID.class)) {
            if(db.update("""
                UPDATE deliveries SET due=?,attempts=attempts+1
                WHERE id=? AND state='READY' AND due<=CURRENT_TIMESTAMP
                """,OffsetDateTime.now().plusMinutes(2),id)==0) continue;
            dispatch(id);
        }
    }

    private record Job(String user, UUID notice, String token, int attempts, Category category, boolean deleted) {}
    private void dispatch(UUID id) {
        var jobs=db.query("""
            SELECT i.recipient,i.id,d.token,d.attempts,i.category,i.deleted FROM deliveries d
            JOIN inbox i ON d.notice=i.id JOIN devices v ON d.token=v.token AND v.recipient=i.recipient
            WHERE d.id=?
            """,(rs,i)->new Job(rs.getString(1),rs.getObject(2,UUID.class),rs.getString(3),
                rs.getInt(4),Category.valueOf(rs.getString(5)),rs.getBoolean(6)),id);
        if(jobs.isEmpty()) return;
        var j=jobs.get(0);
        var pref=inbox.preference(j.user(),j.category());
        int code=0;
        String state="CANCELLED",error=null;
        if(!j.deleted() && pref.active() && pref.pushEnabled()) {
            try { code=sender.send(j.token(),inbox.one(j.user(),j.notice())); }
            catch(InterruptedException ex) { Thread.currentThread().interrupt(); error="Interrupted"; }
            catch(Exception ex) { error=ex.getClass().getSimpleName(); }
            state="SENT";
            if(code<200 || code>=300) {
                if(error==null) error="HTTP "+code;
                state=(j.attempts()>=5 || code==400 || code==404)?"FAILED":"READY";
            }
        }
        db.update("UPDATE deliveries SET state=?,error=?,due=? WHERE id=? AND attempts=?",
            state,error,OffsetDateTime.now().plusSeconds(60L << Math.min(4,j.attempts()-1)),id,j.attempts());
    }
}
