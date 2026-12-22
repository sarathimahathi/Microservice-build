package dev.circle;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class Outbox {
    private final JdbcClient db;
    private final KafkaTemplate<String,String> kafka;

    Outbox(JdbcClient db, KafkaTemplate<String,String> kafka) {
        this.db = db;
        this.kafka = kafka;
    }

    record Event(long id, String payload) {}

    @Scheduled(fixedDelay = 500)
    void publish() throws Exception {
        var pending = db.sql("""
            select id, row_to_json(e)::text as payload from outbox e
            where sent_at is null order by id limit 100
            """).query(Event.class).list();
        for (Event event : pending) {
            // Wait for the broker. A crash before marking sent can cause a repeat.
            kafka.send("circle-domain", "circle", event.payload()).get();
            db.sql("update outbox set sent_at=now() where id=?").param(event.id()).update();
        }
    }
}
