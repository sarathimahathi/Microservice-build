package com.circleup.notifications;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.*;
import org.springframework.web.socket.config.annotation.*;
import org.springframework.web.socket.handler.*;

@Configuration
@EnableWebSocket
class Live extends TextWebSocketHandler implements WebSocketConfigurer {
    private final Map<String,WebSocketSession> clients=new ConcurrentHashMap<>();
    private final ObjectMapper json;
    Live(ObjectMapper json) { this.json=json; }
    @org.springframework.beans.factory.annotation.Value("${WEB_ORIGINS:http://localhost:5173,http://localhost:9080}")
    private String[] origins;
    public void registerWebSocketHandlers(WebSocketHandlerRegistry routes) {
        routes.addHandler(this,"/ws/notifications").setAllowedOrigins(origins);
    }
    public void afterConnectionEstablished(WebSocketSession s) throws Exception {
        if(s.getPrincipal()==null) { s.close(CloseStatus.POLICY_VIOLATION); return; }
        clients.put(s.getId(),new ConcurrentWebSocketSessionDecorator(s,5000,65536));
    }
    public void afterConnectionClosed(WebSocketSession s,CloseStatus status) { clients.remove(s.getId()); }

    // Close expired connections even while idle so the next arrival uses a fresh ticket.
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=10000)
    void expire() {
        for(var s:clients.values()) {
            if(s.getPrincipal() instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken jwt
                    && !java.time.Instant.now().isBefore(jwt.getToken().getExpiresAt())) {
                try { s.close(CloseStatus.POLICY_VIOLATION); }
                catch(java.io.IOException ignored) { clients.remove(s.getId()); }
            }
        }
    }

    @TransactionalEventListener
    public void deliver(Arrival arrival) {
        send(arrival.recipient(),arrival.notice());
    }

    @TransactionalEventListener
    public void ring(RingArrival arrival) {
        var signal=arrival.signal();
        if(signal.expiresAt()!=null && !signal.expiresAt().isAfter(java.time.Instant.now())) return;
        send(arrival.recipient(),signal);
    }

    private void send(String recipient,Object payload) {
        for(var s:clients.values()) {
            if(!recipient.equals(s.getPrincipal().getName())) continue;
            try {
                if(s.getPrincipal() instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken jwt
                    && !java.time.Instant.now().isBefore(jwt.getToken().getExpiresAt())) {
                    s.close(CloseStatus.POLICY_VIOLATION);
                    continue;
                }
                s.sendMessage(new TextMessage(json.writeValueAsString(payload)));
            } catch(Exception ex) { clients.remove(s.getId()); }
        }
    }
}
