package com.circleup.notifications;

import java.security.Principal;
import java.time.*;
import java.util.*;
import jakarta.validation.*;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

enum EventKind {
    GROUP_INVITATION(Category.GROUP,"Group invitation"),
    CHAT_MESSAGE(Category.CHAT,"New message"),
    EXPENSE_ADDED(Category.EXPENSE,"Expense added"),
    MEDIA_SHARED(Category.MEDIA,"Media shared"),
    EVENT_CHANGED(Category.EVENT,"Group event"),
    EVENT_REMINDER(Category.EVENT,"Event reminder"),
    CALL_RINGING, CALL_ANSWERED, CALL_CANCELLED, CALL_REJECTED, CALL_ENDED, CALL_MISSED;
    final Category category;
    final String title;
    EventKind() { this(Category.CALL,"Call"); }
    EventKind(Category category,String title) { this.category=category; this.title=title; }
}

record DomainEvent(@NotBlank @Size(max=150) String eventId,
                   @NotBlank @Size(max=128) String recipient,
                   @NotNull EventKind type,
                   @Size(max=1000) String body,
                   @Size(max=128) String callId, Instant expiresAt) {}

@Service
class DomainEvents {
    private final Validator validator;
    private final Inbox inbox;
    private final Rings rings;
    DomainEvents(Validator validator,Inbox inbox,Rings rings) {
        this.validator=validator; this.inbox=inbox; this.rings=rings;
    }
    @Transactional
    public Receipt accept(DomainEvent e) {
        if(e==null || !validator.validate(e).isEmpty()) throw new IllegalArgumentException("Invalid event");
        if(e.type().category==Category.CALL) {
            if(e.callId()==null || e.callId().isBlank()) throw new IllegalArgumentException("Missing callId");
            return rings.apply(e);
        }
        if(e.body()==null || e.body().isBlank()) throw new IllegalArgumentException("Missing body");
        return inbox.accept(new Message(e.eventId(),e.recipient(),e.type().category,e.type().title,e.body()));
    }
}

@RestController
@RequestMapping("/api/notifications")
class EventApi {
    private final DomainEvents events;
    private final Rings rings;
    EventApi(DomainEvents events,Rings rings) { this.events=events; this.rings=rings; }

    @PostMapping("/events")
    Receipt publish(@Valid @RequestBody DomainEvent e) {
        try { return events.accept(e); }
        catch(IllegalArgumentException ex) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,ex.getMessage()); }
    }

    @GetMapping("/rings")
    List<RingSignal> active(Principal p) { return rings.active(p.getName()); }
}
