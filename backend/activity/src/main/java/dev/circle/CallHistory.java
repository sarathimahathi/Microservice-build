package dev.circle;

import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class CallHistory {
    private final JdbcClient db;
    private final ObjectMapper json;
    private final Activity activity;

    CallHistory(JdbcClient db, ObjectMapper json, Activity activity) {
        this.db = db;
        this.json = json;
        this.activity = activity;
    }

    @Bean
    NewTopic callTopic() { return new NewTopic("call-started", 1, (short)1); }

    record Started(UUID group, UUID room, boolean video, String author, String name) {}

    @Transactional
    @KafkaListener(topics="call-started", groupId="activity-history")
    public void recordCall(String payload) throws Exception {
        var call = json.readValue(payload, Started.class);
        int inserted = db.sql("""
            insert into posts(gid,author,name,kind,body,detail)
            values (?,?,?,'call',?,?) on conflict do nothing
            """).params(call.group, call.author, call.name,
                call.video ? "Video call" : "Audio call", call.room.toString()).update();
        if (inserted == 1) activity.signal(call.group, "call");
    }
}
