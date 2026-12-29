package com.circleup.calls;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
@Transactional
public class CallService {
    static final int MAX_PARTICIPANTS = 15;
    private final CallRepository repo;
    private final LiveKit media;

    CallService(CallRepository repo, LiveKit media) {
        this.repo = repo;
        this.media = media;
    }

    public Call start(long groupId, long user, Call.Type type, Long recipient) {
        if (groupId <= 0 || type == null) throw new ResponseStatusException(BAD_REQUEST, "Check group ID and call type");
        if (recipient!=null && recipient==user) throw new ResponseStatusException(BAD_REQUEST,"Choose another member");
        checkAccess(groupId,user,recipient);
        return create(groupId,user,type,recipient);
    }

    // Only used after the controller has locked and verified a guest invitation.
    Call startLinkedCall(long groupId,long user,Call.Type type) {
        checkPolicy(groupId,null);
        return create(groupId,user,type,null);
    }

    private Call create(long groupId,long user,Call.Type type,Long recipient) {
        UUID id = UUID.randomUUID();
        int inserted = repo.db().update("INSERT INTO call_rooms(id,group_id,host_id,kind,recipient_id) VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING",
                id,groupId,user,type.name(),recipient);
        if (inserted == 0) throw new ResponseStatusException(CONFLICT, "Group already has an active call");
        // Acquire both reservations in stable order, even for simultaneous reverse calls.
        if (recipient!=null && recipient<user) repo.add(id,recipient,true);
        repo.add(id,user,false);
        if (recipient!=null && recipient>user) repo.add(id,recipient,true);
        publish(id,"CallStarted");
        publish(id,"CallRinging");
        return get(id);
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Call get(UUID id) { return repo.load(id,false); }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public List<Call> history(long groupId,long user) {
        return repo.db().queryForList("""
                SELECT id FROM call_rooms WHERE group_id=? AND (recipient_id IS NULL OR host_id=? OR recipient_id=?)
                AND (NOT restricted OR host_id=? OR EXISTS (
                  SELECT FROM call_invites i JOIN demo_guests g ON g.subject=i.recipient
                  WHERE i.call_id=call_rooms.id AND g.id=?))
                ORDER BY ended_at IS NULL DESC, started_at DESC LIMIT 20
                """, UUID.class,groupId,user,user,user,user).stream().map(this::get).toList();
    }

    private void checkAccess(long group,long user,Long recipient) {
        for(long member : recipient==null ? new long[]{user} : new long[]{user,recipient}) {
            if(repo.db().queryForList("SELECT guest_id FROM demo_members WHERE group_id=? AND guest_id=? FOR SHARE",
                    Long.class,group,member).isEmpty()) throw new ResponseStatusException(FORBIDDEN,"Group membership required");
        }
        checkPolicy(group,recipient);
    }

    private void checkPolicy(long group, Long recipient) {
        var rules=repo.db().queryForList("SELECT * FROM call_policy WHERE group_id=? FOR SHARE",group);
        if(!rules.isEmpty() && (!Boolean.TRUE.equals(rules.getFirst().get("enabled")) ||
                recipient!=null && !Boolean.TRUE.equals(rules.getFirst().get("allow_direct"))))
            throw new ResponseStatusException(FORBIDDEN,"Group policy blocks this call");
    }

    // PostgreSQL delivers the notification only after commit. Consumers can replay the event table.
    private void publish(UUID id,String type) {
        long event=repo.db().queryForObject("""
            INSERT INTO call_events(call_id,event_type,payload)
            SELECT id,?,jsonb_build_object('callId',id,'groupId',group_id,'callerId',host_id,
                'recipientId',recipient_id,'type',kind,'outcome',outcome)
            FROM call_rooms WHERE id=? RETURNING event_id
            """,Long.class,type,id);
        repo.db().queryForList("SELECT pg_notify('circleup_calls',?)",Long.toString(event));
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
        checkAccess(c.groupId(),user,c.recipientId());
        return admit(c,user);
    }

    Call joinLinkedCall(UUID id,long user) {
        Call c=active(id);
        if(c.recipientId()!=null || !repo.openGuestLink(id))
            throw new ResponseStatusException(FORBIDDEN);
        checkPolicy(c.groupId(),null);
        return admit(c,user);
    }

    private Call admit(Call c,long user) {
        UUID id=c.id();
        if (c.mutedByUser().containsKey(user)) return c;
        if(c.recipientId()!=null) {
            if(c.recipientId()!=user) throw new ResponseStatusException(FORBIDDEN,"Private call");
            int accepted=repo.db().update("""
                UPDATE call_rooms SET answered_at=clock_timestamp() WHERE id=? AND answered_at IS NULL
                AND started_at>clock_timestamp()-interval '45 seconds'
                """,id);
            if(accepted!=1) throw new ResponseStatusException(CONFLICT,"Invitation expired");
            if(repo.db().update("UPDATE call_sessions SET pending=false,joined_at=clock_timestamp() WHERE call_id=? AND user_id=? AND pending AND left_at IS NULL",id,user)!=1)
                throw new ResponseStatusException(CONFLICT,"Reservation expired");
            return get(id);
        }
        if (c.answeredAt()==null && c.startedAt().plusSeconds(45).compareTo(java.time.Instant.now())<=0 && !repo.openGuestLink(id))
            throw new ResponseStatusException(CONFLICT,"Invitation expired");
        if (c.mutedByUser().size() >= c.capacity()) throw new ResponseStatusException(CONFLICT, "Call is full");
        repo.add(id,user,false);
        repo.db().update("UPDATE call_rooms SET answered_at=clock_timestamp() WHERE id=? AND answered_at IS NULL",id);
        return get(id);
    }

    public Call mute(UUID id, long user, boolean muted) {
        participant(id,user);
        repo.db().update("UPDATE call_sessions SET muted=? WHERE call_id=? AND user_id=? AND left_at IS NULL",muted,id,user);
        return get(id);
    }

    public LiveKit.Connection token(UUID id, long user) {
        Call c = participant(id,user);
        if (repo.linkGuest(id,user)) checkPolicy(c.groupId(),null);
        else checkAccess(c.groupId(),user,c.recipientId());
        if (!repo.hasMedia(id,null)) media.ensureRoom(id,c.capacity());
        repo.db().update("UPDATE call_sessions SET media_seen=clock_timestamp() WHERE call_id=? AND user_id=? AND left_at IS NULL",id,user);
        return media.ticket(c,user);
    }

    public void heartbeat(UUID id, long user) {
        int count = repo.db().update("""
            UPDATE call_sessions SET presence_seen=clock_timestamp(),
            media_seen=CASE WHEN media_seen IS NOT NULL THEN clock_timestamp() END
            WHERE call_id=? AND user_id=? AND left_at IS NULL AND NOT pending
            """,id,user);
        if (count == 0) throw new ResponseStatusException(CONFLICT,"Session ended");
    }

    public Call leave(UUID id, long user) {
        Call c = participant(id,user);
        return close(id,c.recipientId()!=null || c.mutedByUser().size()==1 ? null : user);
    }

    public Call end(UUID id, long user) {
        if (active(id).hostId()!=user) throw new ResponseStatusException(FORBIDDEN,"Only the host can end the call");
        return close(id,null);
    }

    public Call decline(UUID id,long user) {
        Call c=active(id);
        if(!Objects.equals(c.recipientId(),user)) throw new ResponseStatusException(FORBIDDEN,"Recipient only");
        if(c.answeredAt()!=null) throw new ResponseStatusException(CONFLICT,"Already answered");
        return finish(id,"DECLINED",true);
    }

    public void finishedByProvider(UUID id) {
        if(repo.load(id,true).isActive()) finish(id,"ROOM_FINISHED",false);
    }

    private Call finish(UUID id,String outcome,boolean disconnect) {
        if(disconnect && repo.hasMedia(id,null)) media.disconnect(id,null);
        repo.db().update("UPDATE call_rooms SET outcome=? WHERE id=?",outcome,id);
        repo.close(id,null);
        publish(id,"CallEnded");
        return get(id);
    }

    private Call close(UUID id, Long user) {
        if(user==null) {
            Call c=get(id);
            return finish(id,c.recipientId()!=null && c.answeredAt()==null?"CANCELLED":"ENDED",true);
        }
        if (repo.hasMedia(id,user)) media.disconnect(id,user);
        repo.close(id,user);
        return get(id);
    }

    public void expire(UUID id,long user) {
        Call c = repo.load(id,true);
        if (!c.isActive()) return;
        if(c.answeredAt()==null && c.startedAt().plusSeconds(45).compareTo(java.time.Instant.now())<=0 && !repo.openGuestLink(id)) {
            finish(id,"MISSED",true);
            return;
        }
        Boolean stale = repo.db().queryForObject("""
            SELECT EXISTS(SELECT 1 FROM call_sessions WHERE call_id=? AND user_id=? AND left_at IS NULL
            AND NOT pending AND (coalesce(media_seen,presence_seen,joined_at) < now()-interval '3 minutes' OR disconnected_at < now()-interval '45 seconds') FOR UPDATE)
            """,Boolean.class,id,user);
        if (Boolean.TRUE.equals(stale)) leave(id,user);
    }
}
