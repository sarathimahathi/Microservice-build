package com.circleup.notifications;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

@RestController
class SocketTickets {
    private record Ticket(JwtAuthenticationToken user, Instant deadline) {}
    private final Map<String,Ticket> tickets=new ConcurrentHashMap<>();

    @PostMapping("/api/notifications/ticket")
    Map<String,String> issue(JwtAuthenticationToken user) {
        Instant now=Instant.now();
        tickets.values().removeIf(t -> !now.isBefore(t.deadline()));
        String key=UUID.randomUUID().toString();
        tickets.put(key,new Ticket(user,now.plusSeconds(20)));
        return Map.of("ticket",key);
    }

    JwtAuthenticationToken take(String key) {
        var t=key==null?null:tickets.remove(key);
        Instant now=Instant.now();
        return t!=null && now.isBefore(t.deadline()) && now.isBefore(t.user().getToken().getExpiresAt())
            ? t.user() : null;
    }
}
