package dev.circle;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

@Component
class CallEvents {
    private final JdbcClient db;
    private final KafkaTemplate<String,String> kafka;
    private final ObjectMapper json;

    CallEvents(JdbcClient db, KafkaTemplate<String,String> kafka, ObjectMapper json) {
        this.db = db;
        this.kafka = kafka;
        this.json = json;
    }

    record Started(UUID group, UUID room, boolean video, String author, String name) {}
    record Pending(long id, UUID gid, String payload) {}

    // Save the event in the room transaction. Activity owns the chat history.
    void started(UUID group, UUID room, boolean video, Jwt user) throws Exception {
        var event = new Started(group, room, video, user.getSubject(), user.getClaimAsString("preferred_username"));
        db.sql("insert into call_events(gid,payload) values (?,?)")
            .params(group, json.writeValueAsString(event)).update();
    }

    void ended(UUID group) {
        kafka.send("circle", group.toString(), group + ":ended");
    }

    @Scheduled(fixedDelay=300)
    void publish() throws Exception {
        for (var event : db.sql("select * from call_events order by id limit 100").query(Pending.class).list()) {
            kafka.send("call-started", event.gid.toString(), event.payload).get(5, TimeUnit.SECONDS);
            db.sql("delete from call_events where id=?").param(event.id).update();
        }
    }
}
