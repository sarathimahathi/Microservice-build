package com.circleup.calls;

import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

// Links are local to this demo server process. A restart invalidates the links and passes.
@Service
public class GuestLinks {
    private record Link(UUID invite, Instant until) {}
    private final Map<UUID,Link> links = new ConcurrentHashMap<>();
    private final Map<String,Instant> passes = new ConcurrentHashMap<>();
    private final DemoDirectory directory;
    GuestLinks(DemoDirectory directory) { this.directory=directory; }
    public record Entry(DemoDirectory.Guest guest, DemoDirectory.Group group) {}

    public UUID issue(long user,long group) {
        var membership=directory.groups(user).stream().filter(g->g.id()==group).findFirst()
                .orElseThrow(()->new ResponseStatusException(FORBIDDEN,"Group membership required"));
        UUID key=UUID.randomUUID();
        links.put(key,new Link(membership.invite(),Instant.now().plus(Duration.ofHours(24))));
        return key;
    }

    public UUID resolve(UUID key) {
        Link link=key==null ? null : links.get(key);
        if(link==null || !link.until().isAfter(Instant.now()))
            throw new ResponseStatusException(GONE,"This guest link expired. Ask for a new invitation.");
        return link.invite();
    }
    public Entry enter(UUID key, String name) {
        UUID invite=resolve(key);
        var guest=directory.register(name);
        var group=directory.join(guest.id(),invite);
        passes.put("Bearer "+guest.token(),Instant.now().plus(Duration.ofHours(24)));
        return new Entry(guest,new DemoDirectory.Group(group.id(),group.name(),null));
    }

    public boolean limited(String auth) {
        return auth!=null && passes.getOrDefault(auth,Instant.EPOCH).isAfter(Instant.now());
    }

    @Scheduled(fixedDelay=3600000)
    public void prune(){
        Instant now=Instant.now();
        links.values().removeIf(l->l.until().isBefore(now));
        passes.values().removeIf(t->t.isBefore(now));
    }
}
