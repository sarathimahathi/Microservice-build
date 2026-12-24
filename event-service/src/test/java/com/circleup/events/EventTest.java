package com.circleup.events;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=${TEST_DB_URL}","circle.kafka.enabled=false","circle.grpc.port=0"})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="TEST_DB_URL",matches="jdbc:postgresql:.*")
class EventTest {
    @Autowired MockMvc api;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired EventService service;
    static final String BASE="/api/groups/temple-trip/events", H="X-User-Id";
    String body(int capacity) throws Exception {
        return json.writeValueAsString(new EventRequest("Trip",null,"Chennai",
                Instant.now().plusSeconds(600),Instant.now().plusSeconds(3600),capacity,15,null,null,null,null,null));
    }
    String create() throws Exception {
        var result=api.perform(post(BASE).header(H,"sasmitha").contentType("application/json").content(body(2)))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.going").value(1)).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).get("id").asText();
    }
    int join(String id,String name) throws Exception {
        return api.perform(put(BASE+"/"+id+"/rsvp").header(H,name).contentType("application/json")
            .content("{\"response\":\"GOING\"}")).andReturn().getResponse().getStatus();
    }
    @Test void permissions() throws Exception {
        String path=BASE+"/"+create();
        api.perform(get(BASE)).andExpect(status().isUnauthorized());
        api.perform(get(BASE).header(H,"outsider")).andExpect(status().isForbidden());
        api.perform(get(path.replace("temple-trip","weekend")).header(H,"sarathi")).andExpect(status().isNotFound());
        api.perform(post(path+"/cancel").header(H,"sarathi")).andExpect(status().isForbidden());
    }
    @Test void lifecycle() throws Exception {
        String id=create(),path=BASE+"/"+id;
        api.perform(put(path).header(H,"sasmitha").contentType("application/json").content(body(3)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.capacity").value(3));
        assertEquals(200,join(id,"sarathi"));
        assertEquals(200,join(id,"sarathi"));
        api.perform(get(path+"/participants").header(H,"sarathi")).andExpect(jsonPath("$.length()").value(2));
        api.perform(post(path+"/cancel").header(H,"sasmitha")).andExpect(jsonPath("$.status").value("CANCELLED"));
        assertEquals(409,join(id,"padmanaban"));
    }
    @Test void lastSeat() throws Exception {
        String id=create();
        try (var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->join(id,"sarathi"));
            var b=pool.submit(()->join(id,"padmanaban"));
            assertEquals(List.of(200,409),java.util.stream.Stream.of(a.get(),b.get()).sorted().toList());
        }
    }
    @Test void reminderOnce() throws Exception {
        UUID id=UUID.fromString(create());
        service.reminders();
        service.reminders();
        assertEquals(1,db.queryForObject("SELECT count(*) FROM event_outbox WHERE event_id=? AND kind='ReminderDue'",
                                       Integer.class,id));
    }
    @Test void invalidCapacity() throws Exception {
        api.perform(post(BASE).header(H,"sasmitha").contentType("application/json").content(body(0)))
           .andExpect(status().isBadRequest());
    }

    String createExtra(String extra) throws Exception {
        String data=body(1).replace("\"reminderMinutes\":15","\"reminderMinutes\":null");
        var node=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(data);
        node.setAll((com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(extra));
        var result=api.perform(post(BASE).header(H,"sasmitha").contentType("application/json").content(node.toString()))
            .andExpect(status().isCreated()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).get("id").asText();
    }
    void respond(String id,String person,String answer) throws Exception {
        api.perform(put(BASE+"/"+id+"/rsvp").header(H,person).contentType("application/json")
            .content(json.writeValueAsString(Map.of("response",answer)))).andExpect(status().isOk());
    }
    @Test void waitlistOrder() throws Exception {
        String id=createExtra("{}");
        respond(id,"sarathi","WAITLISTED");
        respond(id,"padmanaban","WAITLISTED");
        respond(id,"sarathi","WAITLISTED");
        respond(id,"sasmitha","NOT_GOING");
        assertEquals(200,join(id,"sarathi"));
        assertEquals(409,join(id,"padmanaban"));
        respond(id,"sarathi","MAYBE");
        assertEquals(200,join(id,"padmanaban"));
    }
    @Test void capacityPromotion() throws Exception {
        String id=createExtra("{}");
        respond(id,"sarathi","WAITLISTED");
        api.perform(put(BASE+"/"+id).header(H,"sasmitha").contentType("application/json").content(body(2)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.waiting").value(0)).andExpect(jsonPath("$.going").value(2));
    }
    @Test void cutoff() throws Exception {
        String id=createExtra("{\"deadline\":\""+Instant.now().minusSeconds(60)+"\"}");
        assertEquals(409,join(id,"sarathi"));
        api.perform(put(BASE+"/"+id+"/rsvp").header(H,"sarathi").contentType("application/json")
            .content("{\"response\":\"WAITLISTED\"}")).andExpect(status().isConflict())
            .andExpect(jsonPath("$.detail").value("RSVP deadline has passed"));
    }
    @Test void seriesAndSearch() throws Exception {
        String unique="Unique"+UUID.randomUUID();
        createExtra("{\"frequency\":\"WEEKLY\",\"occurrences\":3,\"title\":\""+unique+"\"}");
        api.perform(get(BASE+"/mine/created").param("q",unique.toLowerCase()).header(H,"sasmitha"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3)).andExpect(jsonPath("$[2].occurrence").value(3));
        api.perform(get(BASE+"/mine/attending").param("q",unique).param("from",Instant.now().toString())
            .param("to",Instant.now().plusSeconds(86400).toString()).header(H,"sasmitha"))
            .andExpect(jsonPath("$.length()").value(1));
        api.perform(get(BASE+"/mine/created").param("q",unique).header(H,"sarathi")).andExpect(jsonPath("$.length()").value(0));
    }
    @Test void multipleReminders() throws Exception {
        String id=createExtra("{\"reminders\":[20,30,20]}");
        service.reminders(); service.reminders();
        api.perform(get(BASE+"/"+id+"/reminders").header(H,"sasmitha")).andExpect(jsonPath("$.length()").value(2));
        assertEquals(2,db.queryForObject("SELECT count(*) FROM event_outbox WHERE event_id=? AND kind='ReminderDue'",
                                       Integer.class,UUID.fromString(id)));
    }
    @Test void auditTrail() throws Exception {
        String path=BASE+"/"+create();
        api.perform(put(path).header(H,"sasmitha").contentType("application/json").content(body(4))).andExpect(status().isOk());
        api.perform(post(path+"/cancel").header(H,"sasmitha").contentType("application/json").content("{\"reason\":\"Rain\"}"))
           .andExpect(jsonPath("$.cancellationReason").value("Rain"));
        api.perform(get(path+"/history").header(H,"sarathi")).andExpect(jsonPath("$.length()").value(3))
            .andExpect(jsonPath("$[1].action").value("Edited"));
    }
    @Test void directory() throws Exception {
        String id=UUID.randomUUID().toString(),jsonId="{\"id\":\""+id+"\"}";
        api.perform(post("/api/local/users").contentType("application/json").content(jsonId)).andExpect(status().isOk());
        api.perform(post("/api/local/users").contentType("application/json").content(jsonId)).andExpect(status().isConflict());
        api.perform(post("/api/local/groups").header(H,id).contentType("application/json").content(jsonId)).andExpect(status().isOk());
        String path="/api/local/groups/"+id+"/members";
        api.perform(post(path).header(H,"sarathi").contentType("application/json").content("{\"id\":\"sarathi\"}")).andExpect(status().isForbidden());
        api.perform(post(path).header(H,id).contentType("application/json").content("{\"id\":\"sarathi\"}")).andExpect(status().isOk());
        api.perform(get("/api/groups/"+id+"/events").header(H,"sarathi")).andExpect(status().isOk());
    }
    @Test void errors() throws Exception {
        api.perform(post(BASE).header(H,"sasmitha").contentType("application/json").content("{"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail").exists());
        api.perform(get(BASE+"/broken").header(H,"sasmitha")).andExpect(status().isBadRequest());
    }

    @Autowired org.springframework.transaction.support.TransactionTemplate tx;

    UUID due(UUID event) {
        service.reminders();
        return db.queryForObject("SELECT id FROM event_outbox WHERE event_id=? AND kind='ReminderDue'",UUID.class,event);
    }
    boolean publish(UUID id,Delivery send) {
        return Boolean.TRUE.equals(tx.execute(s->new ReminderPublisher(db,tx,send).publishOne(id)));
    }
    void retryNow(UUID id) {
        db.update("UPDATE event_outbox SET next_attempt_at=now() WHERE id=?",id);
    }

    @Test void cancelBeforeDue() throws Exception {
        UUID event=UUID.fromString(createExtra("{\"reminders\":[1,2]}"));
        service.cancel("temple-trip",event,"sasmitha","Rain");
        service.reminders();
        assertTrue(service.schedule("temple-trip",event).isEmpty());
        assertEquals(0,db.queryForObject("SELECT count(*) FROM event_outbox WHERE event_id=? AND kind='ReminderDue'",Integer.class,event));
    }

    @Test void cancelDuringRetry() throws Exception {
        UUID event=UUID.fromString(create()),id=due(event);
        assertFalse(publish(id,(k,p)->{throw new TimeoutException();}));
        service.cancel("temple-trip",event,"sasmitha","Rain");
        retryNow(id);
        assertFalse(publish(id,(k,p)->fail("Cancelled reminder sent")));
        assertEquals(true,db.queryForObject("SELECT suppressed_at IS NOT NULL AND published_at IS NULL FROM event_outbox WHERE id=?",Boolean.class,id));
    }

    @Test void editRemovesPendingReminder() throws Exception {
        UUID event=UUID.fromString(create()),id=due(event);
        Instant start=Instant.now().plusSeconds(7200);
        service.save("temple-trip","sasmitha",event,new EventRequest("Rescheduled",null,null,start,
            start.plusSeconds(300),2,15,null,null,null,null,null));
        assertFalse(publish(id,(k,p)->fail("Stale delivery")));
        assertEquals(1,service.schedule("temple-trip",event).size());
    }

    @Test void expiredRetryIsSuppressed() throws Exception {
        UUID event=UUID.fromString(create()),id=due(event);
        db.update("UPDATE events SET starts_at=now()-interval '1 minute' WHERE id=?",event);
        publish(id,(k,p)->fail("Expired delivery"));
        assertNotNull(db.queryForObject("SELECT suppression_reason FROM event_outbox WHERE id=?",String.class,id));
    }

    @Test void onlyOwnerCanEditAndNonMembersCannotViewRoster() throws Exception {
        String path=BASE+"/"+create();
        api.perform(put(path).header(H,"sarathi").contentType("application/json").content(body(8))).andExpect(status().isForbidden());
        for (String suffix : List.of("/history","/participants","/reminders"))
            api.perform(get(path+suffix).header(H,"outsider")).andExpect(status().isForbidden());
        api.perform(put(path+"/rsvp").header(H,"outsider").contentType("application/json")
            .content("{\"response\":\"GOING\"}")).andExpect(status().isForbidden());
    }

    @Test void indiaTimeAndInvalidZone() throws Exception {
        int year=java.time.Year.now().getValue()+2;
        String start=year+"-04-01T00:15:00+05:30";
        UUID event=UUID.fromString(createExtra("{\"startsAt\":\""+start+"\",\"endsAt\":\""+year+"-04-01T01:00:00+05:30\",\"timeZone\":\"Asia/Kolkata\",\"reminders\":[30]}"));
        assertEquals(Instant.parse(year+"-03-31T18:45:00Z"),service.get("temple-trip",event).startsAt());
        assertEquals(Instant.parse(year+"-03-31T18:15:00Z"),db.queryForObject("SELECT due_at FROM event_reminders WHERE event_id=?",java.sql.Timestamp.class,event).toInstant());
        var invalid=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(body(2));
        invalid.put("timeZone","Unknown/Zone");
        api.perform(post(BASE).header(H,"sasmitha").contentType("application/json").content(invalid.toString())).andExpect(status().isBadRequest());
    }

    @Test void weeklySeriesAcrossBothDstChanges() {
        var zone=java.time.ZoneId.of("America/New_York");
        var rules=zone.getRules();
        Instant cursor=Instant.now().plusSeconds(40*86400L);
        Set<Long> lengths=new HashSet<>();
        for(int i=0;i<2;i++){
            var transition=rules.nextTransition(cursor);
            var local=transition.getDateTimeBefore().toLocalDate().minusDays(3).atTime(9,0).atZone(zone);
            Instant start=local.toInstant();
            var first=service.save("temple-trip","sasmitha",null,new EventRequest("Weekly",null,null,start,
                start.plusSeconds(1800),3,30,null,start.minusSeconds(3600),"WEEKLY",2,zone.getId()));
            var second=db.queryForObject("SELECT starts_at FROM events WHERE series_id=? AND occurrence=2",java.sql.Timestamp.class,first.seriesId()).toInstant();
            assertEquals(local.plusWeeks(1),second.atZone(zone));
            lengths.add(java.time.Duration.between(start,second).toHours());
            cursor=transition.getInstant().plusSeconds(86400);
        }
        assertEquals(Set.of(167L,169L),lengths);
    }

    @Test void failedAckRetriesThenStops() throws Exception {
        UUID event=UUID.fromString(create()),id=due(event);
        assertFalse(publish(id,(k,p)->{throw new TimeoutException();}));
        assertTrue(db.queryForObject("SELECT attempts=1 AND published_at IS NULL AND next_attempt_at>now() FROM event_outbox WHERE id=?",Boolean.class,id));
        retryNow(id);
        assertTrue(publish(id,(k,p)->{
            assertEquals(event.toString(),k);
            assertEquals(id.toString(),json.readTree(p).get("messageId").asText());
            return new Delivery.Ack("local",0,22);
        }));
        assertFalse(publish(id,(k,p)->fail("Second acknowledgement")));
        assertTrue(db.queryForObject("SELECT attempts=2 AND kafka_offset=22 AND published_at IS NOT NULL AND last_error IS NULL FROM event_outbox WHERE id=?",Boolean.class,id));
    }

    @Test void parallelPublishersSkipLockedRow() throws Exception {
        UUID id=due(UUID.fromString(create()));
        var locked=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            var first=pool.submit(()->publish(id,(k,p)->{
                locked.countDown();
                assertTrue(release.await(15,TimeUnit.SECONDS));
                return new Delivery.Ack("local",0,1);
            }));
            assertTrue(locked.await(10,TimeUnit.SECONDS));
            try { assertFalse(publish(id,(k,p)->fail("Concurrent send"))); }
            finally { release.countDown(); }
            assertTrue(first.get());
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named="TEST_KAFKA_BOOTSTRAP",matches=".+")
    void brokerAckReplayAndDuplicateConsumerReceipt() throws Exception {
        String servers=System.getenv("TEST_KAFKA_BOOTSTRAP");
        // Keep a dedicated topic across runs. Deleting it can leave locked partitions on Windows.
        String topic="circleup.events.test.replay.v1";
        UUID event=UUID.fromString(create()),id=due(event);
        Map<String,Object> config=Map.of("bootstrap.servers",servers,"enable.auto.commit",false,
            "key.deserializer","org.apache.kafka.common.serialization.StringDeserializer",
            "value.deserializer","org.apache.kafka.common.serialization.StringDeserializer");
        try(var admin=org.apache.kafka.clients.admin.Admin.create(Map.of("bootstrap.servers",servers));
            var producer=KafkaDelivery.producer(servers);
            var consumer=new org.apache.kafka.clients.consumer.KafkaConsumer<String,String>(config)){
            try {
                var spec=new org.apache.kafka.clients.admin.NewTopic(topic,1,(short)1);
                admin.createTopics(List.of(spec)).all().get(40,TimeUnit.SECONDS);
            } catch (ExecutionException ex) {
                if (!(ex.getCause() instanceof org.apache.kafka.common.errors.TopicExistsException)) throw ex;
            }
            assertEquals(1,consumer.partitionsFor(topic).size(),"Replay test needs a single partition");
            var partition=new org.apache.kafka.common.TopicPartition(topic,0);
            consumer.assign(List.of(partition));
            long startOffset=consumer.endOffsets(List.of(partition)).get(partition);
            consumer.seek(partition,startOffset);
            var sender=KafkaDelivery.sender(producer,topic);
            // Simulate losing the DB commit after Kafka has acknowledged the first send.
            tx.executeWithoutResult(s->{
                assertTrue(new ReminderPublisher(db,tx,sender).publishOne(id));
                s.setRollbackOnly();
            });
            assertTrue(publish(id,sender));
            assertFalse(publish(id,sender));
            // Read the complete window, ignoring other runs that might be writing concurrently.
            long stopOffset=consumer.endOffsets(List.of(partition)).get(partition);
            long lastOffset=-1;
            List<String> seen=new ArrayList<>();
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(25);
            while(consumer.position(partition)<stopOffset && System.nanoTime()<end){
                for(var rec:consumer.poll(java.time.Duration.ofMillis(500))){
                    if(rec.offset()>=stopOffset || !event.toString().equals(rec.key())) continue;
                    lastOffset=rec.offset();
                    var msg=json.readTree(rec.value());
                    assertEquals("ReminderDue",msg.path("type").asText());
                    assertEquals(event.toString(),msg.path("eventId").asText());
                    assertEquals("sasmitha",msg.path("attendeeIds").get(0).asText());
                    assertTrue(msg.hasNonNull("dueAt"));
                    seen.add(msg.path("messageId").asText());
                }
            }
            assertEquals(List.of(id.toString(),id.toString()),seen);
            assertTrue(consumer.position(partition)>=stopOffset,"Incomplete replay window");
            tx.executeWithoutResult(s->{
                db.execute("CREATE TEMP TABLE test_receipt(message_id uuid PRIMARY KEY) ON COMMIT DROP");
                int applied=0;
                for(String mid:seen) applied+=db.update("INSERT INTO test_receipt VALUES(?) ON CONFLICT DO NOTHING",UUID.fromString(mid));
                assertEquals(1,applied);
            });
            assertTrue(db.queryForObject("SELECT kafka_topic=? AND kafka_partition=0 AND kafka_offset=? AND published_at IS NOT NULL FROM event_outbox WHERE id=?",Boolean.class,topic,lastOffset,id));
        }
    }
}
