package com.circleup.calls;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
@Transactional
public class CallService {
    private static final int MAX_PARTICIPANTS = 8;
    private final CallRepository repo;
    private final LiveKit media;

    CallService(CallRepository repo, LiveKit media) {
        this.repo = repo;
        this.media = media;
    }

    public Call start(long groupId, long user, Call.Type type) {
        if (groupId <= 0 || type == null) throw new ResponseStatusException(BAD_REQUEST, "Check group ID and call type");
        UUID id = UUID.randomUUID();
        int inserted = repo.db().update("INSERT INTO call_rooms(id,group_id,host_id,kind) VALUES (?,?,?,?) ON CONFLICT DO NOTHING",
                id,groupId,user,type.name());
        if (inserted == 0) throw new ResponseStatusException(CONFLICT, "Group already has an active call");
        repo.add(id,user);
        return get(id);
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Call get(UUID id) { return repo.load(id,false); }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public List<Call> history(long groupId) {
        return repo.db().queryForList("SELECT id FROM call_rooms WHERE group_id=? ORDER BY started_at DESC LIMIT 10",
                UUID.class,groupId).stream().map(this::get).toList();
    }

    // All writers lock the same room row before changing membership.
    private Call active(UUID id) {
        Call c = repo.load(id,true);
        if (!c.isActive()) throw new ResponseStatusException(CONFLICT, "Call has ended");
        return c;
    }

    private Call participant(UUID id, long user) {
        Call c = active(id);
        if (!c.mutedByUser().containsKey(user)) throw new ResponseStatusException(FORBIDDEN, "Join the call first");
        return c;
    }

    public Call join(UUID id, long user) {
        Call c = active(id);
        if (c.mutedByUser().containsKey(user)) return c;
        if (c.mutedByUser().size() >= MAX_PARTICIPANTS) throw new ResponseStatusException(CONFLICT, "Call is full");
        repo.add(id,user);
        return get(id);
    }

    public Call mute(UUID id, long user, boolean muted) {
        participant(id,user);
        repo.db().update("UPDATE call_sessions SET muted=? WHERE call_id=? AND user_id=? AND left_at IS NULL",muted,id,user);
        return get(id);
    }

    public LiveKit.Connection token(UUID id, long user) {
        Call c = participant(id,user);
        if (!repo.hasMedia(id,null)) media.ensureRoom(id,MAX_PARTICIPANTS);
        heartbeat(id,user);
        return media.ticket(c,user);
    }

    public void heartbeat(UUID id, long user) {
        int count = repo.db().update("""
            UPDATE call_sessions SET media_seen=clock_timestamp()
            WHERE call_id=? AND user_id=? AND left_at IS NULL
            """,id,user);
        if (count == 0) throw new ResponseStatusException(CONFLICT,"Session ended");
    }

    public Call leave(UUID id, long user) {
        Call c = participant(id,user);
        return close(id,c.mutedByUser().size()==1 ? null : user);
    }

    public Call end(UUID id, long user) {
        if (active(id).hostId()!=user) throw new ResponseStatusException(FORBIDDEN,"Only the host can end the call");
        return close(id,null);
    }

    private Call close(UUID id, Long user) {
        if (repo.hasMedia(id,user)) media.disconnect(id,user);
        repo.close(id,user);
        return get(id);
    }

    public void expire(UUID id,long user) {
        Call c = repo.load(id,true);
        if (!c.isActive()) return;
        Boolean stale = repo.db().queryForObject("""
            SELECT EXISTS(SELECT 1 FROM call_sessions WHERE call_id=? AND user_id=? AND left_at IS NULL
            AND media_seen < now()-interval '3 minutes' FOR UPDATE)
            """,Boolean.class,id,user);
        if (Boolean.TRUE.equals(stale)) leave(id,user);
    }
}
