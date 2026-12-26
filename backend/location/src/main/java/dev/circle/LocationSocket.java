package dev.circle;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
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
public class LocationSocket extends TextWebSocketHandler implements WebSocketConfigurer, HandshakeInterceptor {
    private final GroupsClient groups;
    private final Map<String,Ticket> tickets = new ConcurrentHashMap<>();
    private final Map<WebSocketSession,Ticket> viewers = new ConcurrentHashMap<>();
    record Ticket(UUID group, Jwt user, Instant deadline) {}

    LocationSocket(GroupsClient groups) { this.groups = groups; }

    @PostMapping("/api/location/{id}/ticket")
    public Map<String,String> issue(@PathVariable UUID id, @AuthenticationPrincipal Jwt user) {
        groups.check(id,user);
        String key = UUID.randomUUID().toString();
        tickets.put(key,new Ticket(id,user,Instant.now().plusSeconds(20)));
        return Map.of("ticket",key);
    }

    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(this,"/ws/location").addInterceptors(this)
            .setHandshakeHandler(new org.springframework.web.socket.server.support.DefaultHandshakeHandler() {{
                setSupportedProtocols("circle");
            }})
            .setAllowedOrigins(System.getenv().getOrDefault("WEB_ORIGINS",
                "http://localhost:5173,http://localhost:9080").split(","));
    }

    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Map<String,Object> attributes) {
        // Browser sends a one-use ticket as a subprotocol, keeping it out of URL logs.
        String key = request.getHeaders().getFirst("Sec-WebSocket-Protocol");
        Ticket ticket = key == null || !key.startsWith("circle,") ? null : tickets.remove(key.substring(7).trim());
        if (ticket == null || !ticket.deadline.isAfter(Instant.now()) || !allowed(ticket)) {
            response.setStatusCode(org.springframework.http.HttpStatus.UNAUTHORIZED);
            return false;
        }
        attributes.put("ticket",ticket);
        return true;
    }

    public void afterHandshake(ServerHttpRequest req, ServerHttpResponse res,
                               WebSocketHandler handler, Exception error) {}

    public void afterConnectionEstablished(WebSocketSession session) {
        viewers.put(session,(Ticket)session.getAttributes().get("ticket"));
    }

    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        viewers.remove(session);
    }

    private boolean allowed(Ticket t) {
        if (t.user.getExpiresAt()==null || !t.user.getExpiresAt().isAfter(Instant.now())) return false;
        try {
            groups.check(t.group,t.user);
            return true;
        } catch (RuntimeException denied) { return false; }
    }

    @Scheduled(fixedDelay=15000)
    void cleanup() {
        tickets.values().removeIf(t -> !t.deadline.isAfter(Instant.now()));
        viewers.forEach((session,t) -> {
            if (!allowed(t)) disconnect(session);
        });
    }

    private void disconnect(WebSocketSession session) {
        viewers.remove(session);
        try { session.close(); } catch (java.io.IOException ignored) {}
    }

    void changed(UUID group) {
        viewers.forEach((session,t) -> {
            if (!t.group.equals(group)) return;
            if (!allowed(t)) { disconnect(session); return; }
            try {
                // Clients fetch coordinates via authenticated REST after this notification.
                synchronized (session) { session.sendMessage(new TextMessage("changed")); }
            } catch (Exception closed) { disconnect(session); }
        });
    }
}
