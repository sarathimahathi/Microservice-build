package com.circleup.notifications;

import java.time.Instant;
import java.util.UUID;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
    "app.auth=local","app.fcm=false","app.kafka=false","server.address=127.0.0.1",
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=postgres","spring.datasource.password="})
@Transactional
class PreferenceTest {
    @Autowired Inbox inbox;
    @Autowired Validator validator;
    @Autowired ApplicationEventPublisher publisher;
    @Autowired JdbcTemplate db;
    final String user="pref-"+UUID.randomUUID();
    Message message(Category c) {return new Message(UUID.randomUUID().toString(),user,c,"Test","Hello");}
    @Test void temporaryMuteAndAutomaticExpiry() throws Exception {
        inbox.set(user,Category.CALL,new Preference(true,true,Instant.now().plusSeconds(2)));
        assertEquals("MUTED",inbox.accept(message(Category.CALL)).status());
        assertTrue(inbox.list(user,false,10,0).isEmpty());
        Thread.sleep(2300);
        assertEquals("CREATED",inbox.accept(message(Category.CALL)).status());
    }
    @Test void independentCategories() {
        inbox.set(user,Category.CALL,new Preference(false,true,null));
        for(Category c:Category.values())
            assertEquals(c==Category.CALL?"MUTED":"CREATED",inbox.accept(message(c)).status());
    }
    @Test void pushDisabledAndRetriesExhausted() {
        var enabled=new Inbox(db,validator,publisher,true);
        db.update("INSERT INTO devices(token,recipient) VALUES(?,?)",user,user);
        inbox.set(user,Category.CHAT,new Preference(true,false,null));
        var receipt=enabled.accept(message(Category.CHAT));
        assertEquals("CREATED",receipt.status());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM deliveries WHERE notice=?",Integer.class,receipt.id()));
        var other=enabled.accept(message(Category.EVENT));
        var retry=new Push(inbox,(token,n)->503);
        for(int i=1;i<=5;i++) {
            db.update("UPDATE deliveries SET due=CURRENT_TIMESTAMP WHERE notice=?",other.id());
            retry.drain();
            assertEquals(i<5?"READY":"FAILED",db.queryForObject("SELECT state FROM deliveries WHERE notice=?",String.class,other.id()));
        }
    }
}
