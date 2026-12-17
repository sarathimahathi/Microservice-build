package com.circleup.calls;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class CallController {
    private final CallService calls;

    public CallController(CallService calls) {
        this.calls = calls;
    }

    public record StartRequest(Call.Type type) {}
    public record MuteRequest(Boolean muted) {}

    // Local demo only. Replace this header with the authenticated identity.
    @ModelAttribute("user")
    public long user(@RequestHeader("X-User-Id") long id) {
        if (id <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid user ID");
        return id;
    }

    @PostMapping("/groups/{groupId}/calls")
    @ResponseStatus(HttpStatus.CREATED)
    public Call start(@PathVariable long groupId, @ModelAttribute("user") long user,
                      @RequestBody StartRequest request) {
        return calls.start(groupId, user, request.type());
    }

    @GetMapping("/calls/{id}")
    public Call get(@PathVariable UUID id) {
        return calls.get(id);
    }

    @PostMapping("/calls/{id}/join")
    public Call join(@PathVariable UUID id, @ModelAttribute("user") long user) {
        return calls.join(id, user);
    }

    @PatchMapping("/calls/{id}/mute")
    public Call mute(@PathVariable UUID id, @ModelAttribute("user") long user,
                     @RequestBody MuteRequest request) {
        if (request.muted() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide muted as true or false");
        }
        return calls.mute(id, user, request.muted());
    }

    @PostMapping("/calls/{id}/leave")
    public Call leave(@PathVariable UUID id, @ModelAttribute("user") long user) {
        return calls.leave(id, user);
    }

    @PostMapping("/calls/{id}/end")
    public Call end(@PathVariable UUID id, @ModelAttribute("user") long user) {
        return calls.end(id, user);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> error(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("message", ex.getReason()));
    }
}
