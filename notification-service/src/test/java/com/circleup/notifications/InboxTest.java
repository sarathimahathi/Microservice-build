package com.circleup.notifications;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.*;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
    "app.auth=local","app.fcm=false","app.kafka=false","server.address=127.0.0.1",
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=postgres","spring.datasource.password="})
class InboxTest {
    @LocalServerPort int port;
    @Autowired Inbox inbox;
    @Autowired ObjectMapper json;
    final String user="test-"+UUID.randomUUID();
    final HttpClient client=HttpClient.newHttpClient();
    String call(String actor,String method,String path,String body,int status) throws Exception {
        var req=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/notifications"+path))
            .header("Content-Type","application/json").method(method,HttpRequest.BodyPublishers.ofString(body));
        if(actor!=null) req.header("X-User-Id",actor);
        var result=client.send(req.build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(status,result.statusCode(),result.body());
        return result.body();
    }
    String payload() throws Exception {
        return json.writeValueAsString(new Message("evt-1",user,Category.CALL,"Incoming call","Sarathi is calling"));
    }
    @Test void lifecycle() throws Exception {
        String path="/"+json.readTree(call(user,"POST","",payload(),200)).get("id").asText();
        assertTrue(call(user,"POST","",payload(),200).contains("DUPLICATE"));
        call("other","GET",path,"",404);
        call("other","PATCH",path+"/read","",404);
        call("other","DELETE",path,"",404);
        assertEquals(1,json.readTree(call(user,"GET","/unread-count","",200)).path("count").asInt());
        call(user,"PATCH",path+"/read","",200);
        assertEquals("[]",call(user,"GET","?unread=true","",200));
        call(user,"DELETE",path,"",204);
        assertTrue(call(user,"POST","",payload(),200).contains("DUPLICATE"));
        assertEquals("[]",call(user,"GET","","",200));
    }
    @Test void preferencesAndDevices() throws Exception {
        call(user,"PUT","/preferences/CALL","{\"enabled\":false,\"pushEnabled\":true}",200);
        assertTrue(call(user,"POST","",payload(),200).contains("MUTED"));
        String device="{\"token\":\""+user+"\"}";
        call(user,"POST","/devices",device,204);
        call("other","POST","/devices",device,409);
        call(user,"DELETE","/devices",device,204);
    }
    @Test void invalidRequests() throws Exception {
        call(null,"GET","","",403);
        call(user,"POST","","{}",400);
        call(user,"GET","?limit=101","",400);
    }
    @Test void kafkaPayload() throws Exception {
        var events=new Events(inbox,json);
        events.receive(payload());
        events.receive(payload());
        assertEquals(1,inbox.list(user,false,10,0).size());
        assertThrows(IllegalArgumentException.class,()->events.receive("{}"));
    }
    @Test void liveDelivery() throws Exception {
        var received=new CompletableFuture<String>();
        var socket=client.newWebSocketBuilder().header("X-User-Id",user)
            .buildAsync(URI.create("ws://127.0.0.1:"+port+"/ws/notifications"),new WebSocket.Listener(){
                public CompletionStage<?> onText(WebSocket s,CharSequence data,boolean last) {
                    received.complete(data.toString());
                    return null;
                }
            }).join();
        try {
            call(user,"POST","",payload(),200);
            assertTrue(received.get(5,TimeUnit.SECONDS).contains("Incoming call"));
        } finally { socket.abort(); }
    }
    @Test void pushRetries() throws Exception {
        var id=inbox.accept(json.readValue(payload(),Message.class)).id();
        var db=inbox.jdbc();
        UUID job=UUID.randomUUID();
        db.update("INSERT INTO devices(token,recipient) VALUES(?,?)",user,user);
        db.update("INSERT INTO deliveries(id,notice,token) VALUES(?,?,?)",job,id,user);
        new Push(inbox,(token,notice)->503).drain();
        assertEquals("READY",db.queryForObject("SELECT state FROM deliveries WHERE id=?",String.class,job));
        db.update("UPDATE deliveries SET due=CURRENT_TIMESTAMP WHERE id=?",job);
        new Push(inbox,(token,notice)->200).drain();
        assertEquals("SENT",db.queryForObject("SELECT state FROM deliveries WHERE id=?",String.class,job));
        assertEquals(2,db.queryForObject("SELECT attempts FROM deliveries WHERE id=?",Integer.class,job));
    }
    @Test void concurrentReplay() throws Exception {
        var message=json.readValue(payload(),Message.class);
        try(var pool=Executors.newFixedThreadPool(4)) {
            List<Future<Receipt>> results=new ArrayList<>();
            for(int i=0;i<8;i++) results.add(pool.submit(()->inbox.accept(message)));
            Set<UUID> ids=new HashSet<>();
            for(var r:results) ids.add(r.get().id());
            assertEquals(1,ids.size());
        }
    }
}
