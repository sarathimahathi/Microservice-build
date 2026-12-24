package dev.circle;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.context.annotation.Bean;
import java.time.Duration;
import org.springframework.http.server.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.socket.*;
import org.springframework.web.socket.config.annotation.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

@RestController
@EnableWebSocket
public class ChatSocket extends TextWebSocketHandler implements WebSocketConfigurer, HandshakeInterceptor {
    private final ChatStore store;
    private final ObjectMapper json;
    private static final String CHANNEL="circle:chat:events:v1";
    private static final String PREFIX="circle:chat:ticket:";
    private final StringRedisTemplate redis;
    record Broadcast(List<String> audience, Object event) {}
    private final Map<WebSocketSession,Ticket> clients = new ConcurrentHashMap<>();
    record Ticket(String uid, Instant deadline, Instant expires) {}
    record Command(String type, UUID room, String body, UUID request) {}

    ChatSocket(ChatStore store,ObjectMapper json,StringRedisTemplate redis) {
        this.store=store; this.json=json; this.redis=redis;
    }

    @Bean
    RedisMessageListenerContainer chatEvents() {
        var bus=new RedisMessageListenerContainer();
        bus.setConnectionFactory(Objects.requireNonNull(redis.getConnectionFactory()));
        bus.addMessageListener((message,pattern)->{
            try {
                var b=json.readValue(message.getBody(),Broadcast.class);
                deliver(b.audience(),b.event());
            } catch(java.io.IOException ex) { throw new IllegalStateException(ex); }
        },new ChannelTopic(CHANNEL));
        return bus;
    }

    @PostMapping("/api/chat/ticket")
    public Map<String,String> ticket(@AuthenticationPrincipal Jwt user) throws java.io.IOException {
        String key = UUID.randomUUID().toString();
        var ticket=new Ticket(store.user(user),Instant.now().plusSeconds(20),user.getExpiresAt());
        redis.opsForValue().set(PREFIX+key,json.writeValueAsString(ticket),Duration.ofSeconds(20));
        return Map.of("ticket",key);
    }

    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(this,"/ws/chat").addInterceptors(this)
            .setHandshakeHandler(new org.springframework.web.socket.server.support.DefaultHandshakeHandler() {{
                setSupportedProtocols("circle");
            }}).setAllowedOrigins(System.getenv().getOrDefault("WEB_ORIGINS",
                "http://localhost:5173,http://localhost:9080").split(","));
    }

    public boolean beforeHandshake(ServerHttpRequest request,ServerHttpResponse response,
                                   WebSocketHandler handler,Map<String,Object> attributes) throws java.io.IOException {
        String key=request.getHeaders().getFirst("Sec-WebSocket-Protocol");
        String raw=key==null || !key.startsWith("circle,") ? null : redis.opsForValue().getAndDelete(PREFIX+key.substring(7).trim());
        Ticket ticket=raw==null ? null : json.readValue(raw,Ticket.class);
        if(ticket==null || !ticket.deadline.isAfter(Instant.now()) || !ticket.expires.isAfter(Instant.now())){
            response.setStatusCode(org.springframework.http.HttpStatus.UNAUTHORIZED);
            return false;
        }
        attributes.put("ticket",ticket);
        return true;
    }
    public void afterHandshake(ServerHttpRequest req,ServerHttpResponse res,WebSocketHandler h,Exception ex) {}
    public void afterConnectionEstablished(WebSocketSession s) {
        s.setTextMessageSizeLimit(160000);
        clients.put(s,(Ticket)s.getAttributes().get("ticket"));
        emit(s,Map.of("type","connected","instance",System.getenv().getOrDefault("HOSTNAME","chat")));
    }
    public void afterConnectionClosed(WebSocketSession s,CloseStatus status) { clients.remove(s); }

    @Scheduled(fixedDelay=10000)
    void expire() {
        clients.forEach((s,t) -> { if(!t.expires.isAfter(Instant.now())) close(s); });
    }
    private void close(WebSocketSession s) {
        clients.remove(s);
        try { s.close(); } catch(Exception ignored) {}
    }
    private void emit(WebSocketSession s,Object event) {
        try {
            synchronized(s) { s.sendMessage(new TextMessage(json.writeValueAsString(event))); }
        } catch(Exception e) { close(s); }
    }
    void push(Collection<String> audience,Object event) {
        try {
            redis.convertAndSend(CHANNEL,json.writeValueAsString(new Broadcast(List.copyOf(audience),event)));
        } catch(com.fasterxml.jackson.core.JsonProcessingException ex) { throw new IllegalStateException(ex); }
        catch(org.springframework.dao.DataAccessException ex) {
            // Database writes already committed. Never tell senders to retry a committed message.
            deliver(audience,event);
        }
    }
    private void deliver(Collection<String> audience,Object event) {
        clients.forEach((s,t) -> {
            if(t.expires.isAfter(Instant.now()) && audience.contains(t.uid)) emit(s,event);
        });
    }
    ChatStore.Message publish(ChatStore.Dispatch result) {
        if(result.audience().isEmpty()) return result.message();
        push(result.audience().stream().map(ChatStore.Person::uid).toList(),
            Map.of("type","message","message",result.message()));
        return result.message();
    }

    protected void handleTextMessage(WebSocketSession s,TextMessage frame) throws Exception {
        Ticket ticket=clients.get(s);
        if(ticket==null || !ticket.expires.isAfter(Instant.now())) { close(s); return; }
        Command c=json.readValue(frame.getPayload(),Command.class);
        if(c==null || c.room==null || c.type==null) { close(s); return; }
        long now=System.currentTimeMillis();
        var attrs=s.getAttributes();
        long window=(long)attrs.getOrDefault("window",0L);
        if (now-window>=10000) { attrs.put("window",now); attrs.put("count",0); }
        int count=(int)attrs.getOrDefault("count",0)+1;
        attrs.put("count",count);
        if(count>50) { close(s); return; }
        try {
            if(c.type.equals("typing") || c.type.equals("stop")) {
                var people=store.audience(c.room,ticket.uid);
                String name=people.stream().filter(p -> p.uid().equals(ticket.uid)).findFirst().orElseThrow().name();
                push(people.stream().map(ChatStore.Person::uid).filter(u -> !u.equals(ticket.uid)).toList(),
                    Map.of("type",c.type,"room",c.room,"uid",ticket.uid,"name",name));
            } else if(c.type.equals("send") && c.request!=null) {
                var message=publish(store.send(c.room,ticket.uid,c.body,null,c.request));
                emit(s,Map.of("type","ack","request",c.request,"message",message));
            }
        } catch(RuntimeException e) {
            if(c.request!=null) emit(s,Map.of("type","error","request",c.request));
        }
    }
}
