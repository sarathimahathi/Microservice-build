package com.circleup.calls;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.kafka.core.KafkaTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="TEST_DB_URL",matches="jdbc:postgresql:.*")
class RecentCallsTest {
    @Test
    void directReminderAndHistory() throws Exception {
        String schema="recent_"+UUID.randomUUID().toString().replace("-","");
        var source=new DriverManagerDataSource(System.getenv("TEST_DB_URL"),
            System.getenv().getOrDefault("DB_USER","postgres"),System.getenv().getOrDefault("DB_PASSWORD",""));
        var db=new JdbcTemplate(source);
        var chat=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        chat.createContext("/api/chat/", exchange->{
            var uid=exchange.getRequestHeaders().getFirst("Authorization");
            byte[] body=("{\"uid\":\""+uid+"\",\"direct\":true,\"members\":[\"a\",\"b\"]}").getBytes();
            exchange.getResponseHeaders().set("Content-Type","application/json");
            exchange.sendResponseHeaders(200,body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        chat.start();
        try {
            Flyway.configure().dataSource(source).schemas(schema).load().migrate();
            source.setSchema(schema);
            var api=new CircleCalls(db,null,"http://127.0.0.1:"+chat.getAddress().getPort());
            var room=UUID.randomUUID();
            var link=api.createLink(room,"a",new CircleCalls.LinkRequest(Call.Type.VIDEO,Instant.now().plusSeconds(86400),false));
            assertTrue(db.queryForObject("SELECT due_at=starts_at-interval '1 minute' FROM direct_reminders JOIN meeting_links ON id=link_id",Boolean.class));
            KafkaTemplate<String,String> kafka=mock(KafkaTemplate.class);
            when(kafka.send(anyString(),anyString(),anyString())).thenReturn(CompletableFuture.completedFuture(null));
            var delivery=new InvitationDelivery(db,kafka);
            delivery.remind();
            verifyNoInteractions(kafka);
            db.update("UPDATE direct_reminders SET due_at=now()");
            delivery.remind();
            delivery.remind();
            var body=org.mockito.ArgumentCaptor.forClass(String.class);
            verify(kafka).send(eq("circleup.events.reminder-due.v1"),eq(link.id().toString()),body.capture());
            var payload=new ObjectMapper().readTree(body.getValue());
            assertEquals("Video call",payload.path("title").asText());
            assertEquals("[\"a\",\"b\"]",payload.path("attendeeIds").toString());

            db.update("INSERT INTO demo_guests(display_name,subject,session_key) VALUES ('a','a',gen_random_uuid()),('b','b',gen_random_uuid())");
            db.update("INSERT INTO demo_groups(title,invite,room) VALUES ('Test',gen_random_uuid(),?)",room);
            var call=UUID.randomUUID();
            db.update("INSERT INTO call_rooms(id,group_id,host_id,recipient_id,kind,ended_at,outcome) VALUES (?,1,1,2,'VIDEO',now(),'MISSED')",call);
            db.update("INSERT INTO call_invites(call_id,recipient) VALUES (?,'b')",call);
            assertTrue(api.recent(room,"a").getFirst().outgoing());
            var incoming=api.recent(room,"b").getFirst();
            assertFalse(incoming.outgoing());
            assertFalse(incoming.joined());
            assertTrue(api.recent(room,"c").isEmpty());
            db.update("INSERT INTO call_sessions(call_id,user_id,left_at) VALUES (?,2,now())",call);
            assertTrue(api.recent(room,"b").getFirst().joined());
        } finally {
            chat.stop(0);
            source.setSchema(null);
            db.execute("DROP SCHEMA IF EXISTS "+schema+" CASCADE");
        }
    }
}
