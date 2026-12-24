package com.circleup.notifications;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/notifications")
class Api {
    private final Inbox inbox;
    Api(Inbox inbox) { this.inbox=inbox; }

    @PostMapping
    Receipt create(@Valid @RequestBody Message message) { return inbox.accept(message); }

    @GetMapping
    List<Notice> list(Principal p,@RequestParam(defaultValue="false") boolean unread,
                      @RequestParam(defaultValue="20") int limit,@RequestParam(defaultValue="0") int offset) {
        return inbox.list(p.getName(),unread,limit,offset);
    }

    @GetMapping("/{id}")
    Notice one(Principal p,@PathVariable UUID id) { return inbox.one(p.getName(),id); }

    @GetMapping("/unread-count")
    Map<String,Long> count(Principal p) {
        return Map.of("count",inbox.jdbc().queryForObject(
            "SELECT COUNT(*) FROM inbox WHERE recipient=? AND deleted=false AND read_at IS NULL",Long.class,p.getName()));
    }

    @PatchMapping("/{id}/read")
    Notice read(Principal p,@PathVariable UUID id) {
        inbox.jdbc().update("UPDATE inbox SET read_at=CURRENT_TIMESTAMP WHERE recipient=? AND id=? AND deleted=false AND read_at IS NULL",p.getName(),id);
        return one(p,id);
    }

    @PatchMapping("/read-all")
    Map<String,Integer> readAll(Principal p) {
        return Map.of("updated",inbox.jdbc().update(
            "UPDATE inbox SET read_at=CURRENT_TIMESTAMP WHERE recipient=? AND deleted=false AND read_at IS NULL",p.getName()));
    }

    @DeleteMapping("/{id}") @ResponseStatus(NO_CONTENT)
    void delete(Principal p,@PathVariable UUID id) {
        if(inbox.jdbc().update("UPDATE inbox SET deleted=true,title='',body='' WHERE recipient=? AND id=? AND deleted=false",p.getName(),id)==0)
            throw new ResponseStatusException(NOT_FOUND);
    }

    @GetMapping("/preferences/{category}")
    Preference get(Principal p,@PathVariable Category category) { return inbox.preference(p.getName(),category); }

    @PutMapping("/preferences/{category}")
    Preference set(Principal p,@PathVariable Category category,@Valid @RequestBody Preference pref) {
        inbox.set(p.getName(),category,pref);
        return pref;
    }

    record Device(@NotBlank @Size(max=2048) String token) {}
    @PostMapping("/devices") @ResponseStatus(NO_CONTENT)
    void register(Principal p,@Valid @RequestBody Device d) {
        inbox.jdbc().update("INSERT INTO devices(token,recipient) VALUES (?,?) ON CONFLICT DO NOTHING",d.token(),p.getName());
        if(!p.getName().equals(inbox.jdbc().queryForObject("SELECT recipient FROM devices WHERE token=?",String.class,d.token())))
            throw new ResponseStatusException(CONFLICT);
    }

    @DeleteMapping("/devices") @ResponseStatus(NO_CONTENT)
    void remove(Principal p,@Valid @RequestBody Device d) {
        inbox.jdbc().update("DELETE FROM devices WHERE recipient=? AND token=?",p.getName(),d.token());
    }
}
