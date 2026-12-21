package dev.circle;
import java.util.*;
import java.time.*;
import java.util.concurrent.*;
import org.springframework.context.annotation.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.socket.*;
import org.springframework.web.socket.config.annotation.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.transaction.annotation.Transactional;

@RestController
@EnableWebSocket
public class Updates extends TextWebSocketHandler implements WebSocketConfigurer {
    private final Activity app;
    private final StringRedisTemplate redis;
    private final JdbcClient db;
    private final KafkaTemplate<String,String> kafka;
    private final Map<WebSocketSession,Long> expires=new ConcurrentHashMap<>();
    private final Map<WebSocketSession,String> clients=new ConcurrentHashMap<>();
    Updates(Activity app,StringRedisTemplate redis,JdbcClient db,KafkaTemplate<String,String> kafka){
        this.app=app;this.redis=redis;this.db=db;this.kafka=kafka;
    }
    @Bean
    public org.apache.kafka.clients.admin.NewTopic topic(){return new org.apache.kafka.clients.admin.NewTopic("circle",1,(short)1);}
    @Override public void registerWebSocketHandlers(WebSocketHandlerRegistry registry){
        registry.addHandler(this,"/api/activity/socket/connect").setAllowedOrigins("http://localhost:5173");
    }
    @PostMapping("/api/activity/{id}/ticket")
    public Map<String,String> ticket(@PathVariable UUID id,@AuthenticationPrincipal Jwt u){
        app.check(id,u);
        String key=UUID.randomUUID().toString();
        redis.opsForValue().set("ticket:"+key,id.toString(),Duration.ofSeconds(20));
        return Map.of("key",key);
    }
    @Override public void afterConnectionEstablished(WebSocketSession s)throws Exception{
        if(clients.size()>5000){s.close();return;}
        s.setTextMessageSizeLimit(128);
        expires.put(s,System.currentTimeMillis()+20000);
    }
    @Override protected void handleTextMessage(WebSocketSession s,TextMessage msg)throws Exception{
        String id=redis.opsForValue().getAndDelete("ticket:"+msg.getPayload());
        if(id==null||clients.containsKey(s)){s.close();return;}
        clients.put(s,id);
        expires.put(s,System.currentTimeMillis()+240000);
        s.sendMessage(new TextMessage("ready"));
    }
    @Override public void afterConnectionClosed(WebSocketSession s,CloseStatus status){clients.remove(s);expires.remove(s);}
    @Scheduled(fixedDelay=10000)
    public void disconnect(){
        expires.forEach((s,until)->{
            if(until<System.currentTimeMillis())try{s.close();}catch(Exception ignored){expires.remove(s);clients.remove(s);}
        });
    }

    // Send only invalidations. Every read still checks group membership.
    @KafkaListener(topics="circle",groupId="circle-web")
    public void notifyClients(String event){
        String[] parts=event.split(":");
        clients.forEach((s,id)->{
            if(id.equals(parts[0]))try{
                synchronized(s){s.sendMessage(new TextMessage(parts[1]));}
            }catch(Exception ignored){clients.remove(s);}
        });
    }
    record Pending(long id,UUID gid,String kind){}
    @Scheduled(fixedDelay=300)
    public void publish()throws Exception{
        for(var item:db.sql("select * from outbox order by id limit 100").query(Pending.class).list()){
            kafka.send("circle",item.gid.toString(),item.gid+":"+item.kind).get(5,TimeUnit.SECONDS);
            db.sql("delete from outbox where id=?").param(item.id).update();
        }
    }
    @Scheduled(fixedDelay=15000)
    @Transactional
    public void reminders(){
        var due=db.sql("delete from reminders where due<=now() returning post").query(Long.class).list();
        for(long post:due){
            UUID id=db.sql("""
                insert into posts(gid,author,name,kind,body,detail)
                select gid,'system','CircleUp','text','Coming up · '||body,'' from posts where id=?
                returning gid
                """).param(post).query(UUID.class).single();
            app.signal(id,"reminder");
        }
    }
}
