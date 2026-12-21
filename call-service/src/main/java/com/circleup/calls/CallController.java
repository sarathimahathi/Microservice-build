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

    private final DemoDirectory directory;
    public CallController(CallService calls, DemoDirectory directory) {
        this.directory = directory;
        this.calls = calls;
    }

    public record StartRequest(Call.Type type, Long recipientId) {}
    public record MuteRequest(Boolean muted) {}

    @ModelAttribute("user")
    public long user(@RequestHeader(value="Authorization",required=false) String auth,
                     @PathVariable Map<String,String> path) {
        long user = directory.identify(auth);
        try {
            if (path.containsKey("groupId")) directory.requireMember(user,Long.parseLong(path.get("groupId")));
            else directory.requireCallMember(user,UUID.fromString(path.get("id")));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid group or call ID");
        }
        return user;
    }

    @PostMapping("/groups/{groupId}/calls")
    @ResponseStatus(HttpStatus.CREATED)
    public Call start(@PathVariable long groupId, @ModelAttribute("user") long user,
                      @RequestBody StartRequest request) {
        return calls.start(groupId, user, request.type(),request.recipientId());
    }

    @GetMapping("/calls/{id}")
    public Call get(@PathVariable UUID id) {
        return calls.get(id);
    }

    @PostMapping("/calls/{id}/join")
    public Call join(@PathVariable UUID id, @ModelAttribute("user") long user) {
        return calls.join(id, user);
    }

    @PostMapping("/calls/{id}/decline")
    public Call decline(@PathVariable UUID id,@ModelAttribute("user") long user) {
        return calls.decline(id,user);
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

    @GetMapping("/groups/{groupId}/calls")
    public java.util.List<Call> history(@PathVariable long groupId,@ModelAttribute("user") long user) {
        return calls.history(groupId,user);
    }

    @PostMapping("/calls/{id}/token")
    public ResponseEntity<LiveKit.Connection> token(@PathVariable UUID id, @ModelAttribute("user") long user) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(calls.token(id,user));
    }

    @PostMapping("/calls/{id}/heartbeat")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void heartbeat(@PathVariable UUID id, @ModelAttribute("user") long user) {
        calls.heartbeat(id,user);
    }

}
