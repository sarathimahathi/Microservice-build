package com.circleup.notifications;

import java.time.*;
import java.util.*;
import java.net.*;
import java.net.http.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
    classes={NotificationApplication.class,GrpcIntegrationTest.TestTokens.class},
    properties={"app.auth=jwt","app.grpc.enabled=true","app.grpc.port=0","app.grpc.bind=127.0.0.1",
        "app.fcm=false","app.kafka=false","server.address=127.0.0.1",
        "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:grpc;MODE=PostgreSQL;DB_CLOSE_DELAY=-1}",
        "spring.datasource.username=postgres","spring.datasource.password="})
class BusinessTest {
    @Autowired ServiceTopics topics;
    @Autowired DomainEvents events;
    @Autowired Inbox inbox;
    @Autowired Rings rings;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    @Autowired ApplicationEventPublisher publisher;
    @LocalServerPort int port;
    final String user=UUID.randomUUID().toString();

    DomainEvent event(EventKind type,String id) {
        return new DomainEvent(UUID.randomUUID().toString(),user,type,"Test",id,Instant.now().plusSeconds(50));
    }

    @Test void invitationChatExpenseMediaReminderAndMissedCall() throws Exception {
        var kinds=Map.of(ServiceTopics.GROUP,EventKind.GROUP_INVITATION,ServiceTopics.CHAT,EventKind.CHAT_MESSAGE,
            ServiceTopics.EXPENSE,EventKind.EXPENSE_ADDED,ServiceTopics.MEDIA,EventKind.MEDIA_SHARED,
            ServiceTopics.EVENT,EventKind.EVENT_REMINDER,ServiceTopics.CALL,EventKind.CALL_MISSED);
        for(var e:kinds.entrySet()) {
            String value=json.writeValueAsString(event(e.getValue(),"id"));
            topics.route(e.getKey(),value);
            topics.route(e.getKey(),value);
        }
        var list=inbox.list(user,true,20,0);
        assertEquals(6,list.size());
        assertEquals(6,list.stream().map(Notice::category).distinct().count());
        assertTrue(list.stream().anyMatch(n->n.title().equals("Missed call")));
        assertThrows(IllegalArgumentException.class,()->topics.route(ServiceTopics.MEDIA,
            json.writeValueAsString(event(EventKind.CHAT_MESSAGE,"id"))));
    }

    @Test void reminderUsesOnlyGoingAttendeesAndMessageId() throws Exception {
        String other=UUID.randomUUID().toString();
        String payload=json.writeValueAsString(Map.of("type","ReminderDue","version",1,
            "eventId","event","messageId","job1","title","Temple Trip","startsAt","2030-10-01T09:00:00Z",
            "attendeeIds",List.of(user,user),"organizer",other));
        topics.route(ServiceTopics.REMINDER,payload);
        topics.route(ServiceTopics.REMINDER,payload);
        topics.route(ServiceTopics.REMINDER,payload.replace("job1","job2"));
        assertEquals(2,inbox.unreadCount(user));
        assertEquals(0,inbox.unreadCount(other));
    }

    @Test void allStopReasonsAndDelayedStart() {
        for(var kind:List.of(EventKind.CALL_ANSWERED,EventKind.CALL_REJECTED,EventKind.CALL_CANCELLED,EventKind.CALL_ENDED)) {
            String id=kind.name();
            var start=event(EventKind.CALL_RINGING,id);
            assertEquals("RINGING",events.accept(start).status());
            assertEquals("DUPLICATE",events.accept(start).status());
            assertEquals(1,rings.active(user).size());
            events.accept(event(kind,id));
            assertTrue(rings.active(user).isEmpty());
            assertEquals("IGNORED",events.accept(event(EventKind.CALL_RINGING,id)).status());
        }
        events.accept(event(EventKind.CALL_CANCELLED,"early"));
        assertEquals("IGNORED",events.accept(event(EventKind.CALL_RINGING,"early")).status());
        assertEquals(0,inbox.unreadCount(user));
    }

    @Test void expiryAndAlreadyStaleCallsProduceOnlyOneMissedNoticePerCall() {
        events.accept(event(EventKind.CALL_RINGING,"test"));
        db.update("UPDATE call_rings SET expires_at=? WHERE recipient=?",OffsetDateTime.now().minusSeconds(5),user);
        rings.expire();
        rings.expire();
        events.accept(event(EventKind.CALL_MISSED,"test"));
        assertTrue(rings.active(user).isEmpty());
        assertEquals(1,inbox.unreadCount(user));
        assertEquals("EXPIRED",events.accept(new DomainEvent("old",user,EventKind.CALL_RINGING,null,
            "other",Instant.now().minusSeconds(5))).status());
        assertEquals(2,inbox.unreadCount(user));
        inbox.set(user,Category.CALL,new Preference(false,true,null));
        assertEquals("MUTED",events.accept(event(EventKind.CALL_RINGING,"quiet")).status());
    }

    @Test void queuedRingsCancelledAndFcmLifetimeIsZero() {
        db.update("INSERT INTO devices(token,recipient) VALUES(?,?)",user,user);
        var enabled=new Rings(db,inbox,tx,publisher,true);
        tx.executeWithoutResult(s->enabled.apply(event(EventKind.CALL_RINGING,"test")));
        tx.executeWithoutResult(s->enabled.apply(event(EventKind.CALL_REJECTED,"test")));
        AtomicInteger stops=new AtomicInteger();
        new RingWorker(db,inbox,(token,signal)->{
            assertEquals("RING_STOP",signal.type());
            stops.incrementAndGet();
            return 200;
        }).deliver();
        assertEquals(1,stops.get());
        assertEquals(1,db.queryForObject("SELECT count(*) FROM ring_push WHERE recipient=? AND status='CANCELLED'",Integer.class,user));
        var message=Firebase.ringMessage("test",new RingSignal("RING_START","id","RINGING",Instant.now().plusSeconds(10)));
        assertEquals("0s",json.valueToTree(message).at("/android/ttl").asText());
        assertEquals("0",json.valueToTree(message).at("/apns/headers/apns-expiration").asText());
        assertEquals("0",json.valueToTree(message).at("/webpush/headers/TTL").asText());
    }

    @Test void readerCannotPublishAndOtherUsersCannotReadOrReceiveRings() throws Exception {
        String base="http://127.0.0.1:"+port+"/api/notifications";
        try(var client=HttpClient.newHttpClient()) {
            var q=new LinkedBlockingQueue<String>();
            var ws=client.newWebSocketBuilder().header("Authorization","Bearer reader-"+user)
                .buildAsync(URI.create("ws://127.0.0.1:"+port+"/ws/notifications"),new WebSocket.Listener(){
                    public CompletionStage<?> onText(WebSocket s,CharSequence text,boolean last) {
                        q.add(text.toString()); s.request(1); return null;
                    }
                }).join();
            try {
                var req=HttpRequest.newBuilder(URI.create(base+"/events")).header("Authorization","Bearer reader-"+user)
                    .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(
                        json.writeValueAsString(event(EventKind.CALL_RINGING,"x")))).build();
                assertEquals(403,client.send(req,HttpResponse.BodyHandlers.ofString()).statusCode());
                events.accept(new DomainEvent("other",user+"2",EventKind.CALL_RINGING,null,"private",Instant.now().plusSeconds(30)));
                events.accept(event(EventKind.CALL_RINGING,"mine"));
                assertTrue(q.poll(5,TimeUnit.SECONDS).contains("mine"));
                var read=HttpRequest.newBuilder(URI.create(base+"/rings")).header("Authorization","Bearer reader-other").GET().build();
                assertEquals("[]",client.send(read,HttpResponse.BodyHandlers.ofString()).body());
                events.accept(event(EventKind.CALL_ANSWERED,"mine"));
                assertTrue(q.poll(5,TimeUnit.SECONDS).contains("RING_STOP"));
                events.accept(new DomainEvent("end",user+"2",EventKind.CALL_ENDED,null,"private",null));
                assertNull(q.poll(150,TimeUnit.MILLISECONDS));
            } finally { ws.abort(); }
        }
    }
}
