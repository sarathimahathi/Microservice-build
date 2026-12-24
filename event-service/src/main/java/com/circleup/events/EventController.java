package com.circleup.events;

import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;

@RestController
@RequestMapping("/api/groups/{group}/events")
public class EventController {
    private final Access access;
    private final EventService service;
    public EventController(Access access, EventService service) {
        this.access=access;
        this.service=service;
    }

    enum Answer { GOING, MAYBE, NOT_GOING, WAITLISTED }
    record Rsvp(@NotNull Answer response) {}

    @ModelAttribute("member")
    String member(@PathVariable String group, @RequestHeader(value="X-User-Id", required=false) String user) {
        return access.member(group,user);
    }

    @GetMapping({"","/mine/created","/mine/attending"})
    List<Event> list(@PathVariable String group, @RequestParam(defaultValue="ALL") String status,
                     @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="") String q,
                     @RequestParam(required=false) java.time.Instant from,
                     @RequestParam(required=false) java.time.Instant to,
                     @ModelAttribute("member") String user, jakarta.servlet.http.HttpServletRequest request) {
        return service.list(group,status,page,q,from,to,user,request.getRequestURI());
    }

    @GetMapping("/{id}")
    Event get(@PathVariable String group, @PathVariable UUID id) {
        return service.get(group,id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Event create(@PathVariable String group, @ModelAttribute("member") String user,
                 @Valid @RequestBody EventRequest body) {
        return service.save(group,user,null,body);
    }

    @PutMapping("/{id}")
    Event update(@PathVariable String group, @PathVariable UUID id, @ModelAttribute("member") String user,
                 @Valid @RequestBody EventRequest body) {
        return service.save(group,user,id,body);
    }

    record Cancellation(@jakarta.validation.constraints.Size(max=500) String reason) {}

    @GetMapping("/{id}/history")
    List<Map<String,Object>> history(@PathVariable String group,@PathVariable UUID id) {
        return service.history(group,id);
    }

    @GetMapping("/{id}/reminders")
    List<Map<String,Object>> reminders(@PathVariable String group,@PathVariable UUID id) {
        return service.schedule(group,id);
    }

    @PostMapping("/{id}/cancel")
    Event cancel(@PathVariable String group, @PathVariable UUID id, @ModelAttribute("member") String user,
                 @Valid @RequestBody(required=false) Cancellation body) {
        return service.cancel(group,id,user,body==null?null:body.reason());
    }

    @PutMapping("/{id}/rsvp")
    Event respond(@PathVariable String group, @PathVariable UUID id, @ModelAttribute("member") String user,
                  @Valid @RequestBody Rsvp body) {
        return service.respond(group,id,user,body.response().name());
    }

    @GetMapping("/{id}/participants")
    List<Map<String,Object>> participants(@PathVariable String group, @PathVariable UUID id) {
        return service.participants(group,id);
    }
}
