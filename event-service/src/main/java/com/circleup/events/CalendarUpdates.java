package com.circleup.events;

import org.apache.kafka.clients.producer.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name="circle.kafka.enabled",havingValue="true")
class CalendarUpdates {
    private final JdbcTemplate db;
    private final KafkaProducer<String,String> producer;
    CalendarUpdates(JdbcTemplate db,KafkaProducer<String,String> producer) {
        this.db=db;
        this.producer=producer;
    }

    @Scheduled(fixedDelay=1000)
    void deliver() throws Exception {
        for(var row:db.queryForList("""
            SELECT id,recipient,jsonb_build_object('eventId','calendar:'||id,'recipient',recipient,
                'type','EVENT_CHANGED','body',body)::text AS payload
            FROM calendar_updates ORDER BY id LIMIT 100
            """)) {
            producer.send(new ProducerRecord<>("circleup.event.v1",row.get("recipient").toString(),
                row.get("payload").toString())).get(7,TimeUnit.SECONDS);
            db.update("DELETE FROM calendar_updates WHERE id=?",row.get("id"));
        }
    }
}
