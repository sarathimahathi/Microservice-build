package com.circleup.calls;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.*;

@Service
public class CallService {
    private static final int MAX_PARTICIPANTS = 8;
    private final Map<UUID, Call> calls = new HashMap<>();

    // Lock each operation so two simultaneous requests cannot take the last slot.
    public synchronized Call start(long groupId, long userId, Call.Type type) {
        if (groupId <= 0 || type == null) {
            throw new ResponseStatusException(BAD_REQUEST, "Provide a positive group ID and call type");
        }
        if (calls.values().stream().anyMatch(c -> c.groupId() == groupId && c.isActive())) {
            throw new ResponseStatusException(CONFLICT, "Group already has an active call");
        }
        Call call = new Call(UUID.randomUUID(), groupId, userId, type, Instant.now(),
                             null, Map.of(userId, false));
        calls.put(call.id(), call);
        return call;
    }

    public synchronized Call get(UUID id) {
        Call call = calls.get(id);
        if (call == null) {
            throw new ResponseStatusException(NOT_FOUND, "Call not found");
        }
        return call;
    }

    public synchronized Call join(UUID id, long userId) {
        Call call = activeCall(id);
        if (call.mutedByUser().containsKey(userId)) return call;
        if (call.mutedByUser().size() >= MAX_PARTICIPANTS) {
            throw new ResponseStatusException(CONFLICT, "Call is full");
        }
        var participants = new HashMap<>(call.mutedByUser());
        participants.put(userId, false);
        return update(call, participants);
    }

    public synchronized Call mute(UUID id, long userId, boolean muted) {
        Call call = participantCall(id, userId);
        var participants = new HashMap<>(call.mutedByUser());
        participants.put(userId, muted);
        return update(call, participants);
    }

    public synchronized Call leave(UUID id, long userId) {
        Call call = participantCall(id, userId);
        var participants = new HashMap<>(call.mutedByUser());
        participants.remove(userId);
        return update(call, participants);
    }

    public synchronized Call end(UUID id, long userId) {
        Call call = activeCall(id);
        if (call.hostId() != userId) {
            throw new ResponseStatusException(FORBIDDEN, "Only the host can end the call");
        }
        return update(call, Map.of());
    }

    private Call activeCall(UUID id) {
        Call call = get(id);
        if (!call.isActive()) throw new ResponseStatusException(CONFLICT, "Call has ended");
        return call;
    }

    private Call participantCall(UUID id, long userId) {
        Call call = activeCall(id);
        if (!call.mutedByUser().containsKey(userId)) {
            throw new ResponseStatusException(FORBIDDEN, "Join the call first");
        }
        return call;
    }

    private Call update(Call call, Map<Long, Boolean> participants) {
        Instant endedAt = participants.isEmpty() ? Instant.now() : null;
        Call updated = new Call(call.id(), call.groupId(), call.hostId(), call.type(),
                                call.startedAt(), endedAt, participants);
        calls.put(call.id(), updated);
        return updated;
    }
}
