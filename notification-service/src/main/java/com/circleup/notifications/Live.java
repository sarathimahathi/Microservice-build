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
    public void registerWebSocketHandlers(WebSocketHandlerRegistry routes) {
        routes.addHandler(this,"/ws/notifications");
    }
    public void afterConnectionEstablished(WebSocketSession s) throws Exception {
        if(s.getPrincipal()==null) { s.close(CloseStatus.POLICY_VIOLATION); return; }
        clients.put(s.getId(),new ConcurrentWebSocketSessionDecorator(s,5000,65536));
    }
    public void afterConnectionClosed(WebSocketSession s,CloseStatus status) { clients.remove(s.getId()); }

    @TransactionalEventListener
    public void deliver(Arrival arrival) {
        for(var s:clients.values()) {
            if(!arrival.recipient().equals(s.getPrincipal().getName())) continue;
            try {
                if(s.getPrincipal() instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken jwt
                    && !java.time.Instant.now().isBefore(jwt.getToken().getExpiresAt())) {
                    s.close(CloseStatus.POLICY_VIOLATION);
                    continue;
                }
                s.sendMessage(new TextMessage(json.writeValueAsString(arrival.notice())));
            } catch(Exception ex) { clients.remove(s.getId()); }
        }
    }
}
