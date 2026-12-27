package com.circleup.calls;

import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/calls")
@ConditionalOnProperty(name="chat.url")
class CircleCalls {
    private final JdbcTemplate db;
    private final CallService calls;
    private final String chat;

    CircleCalls(JdbcTemplate db, CallService calls, @Value("${CHAT_URL}") String chat) {
        this.db=db;
        this.calls=calls;
        this.chat=chat;
    }

    record Start(Call.Type type, Set<String> invitees) {}
    record LinkRequest(Call.Type type, java.time.Instant startsAt) {}
    record Link(UUID id, UUID room, Call.Type type, java.time.Instant startsAt,
                java.time.Instant expiresAt, UUID callId) {}

    @PostMapping("/rooms/{room}/links")
    Link createLink(@PathVariable UUID room,@RequestHeader("Authorization") String auth,
                    @RequestBody LinkRequest request) {
        RoomAccess.require(chat,room,auth);
        var now=java.time.Instant.now();
        var start=request.startsAt();
        if(request.type()==null || start!=null && (start.isBefore(now) || start.isAfter(now.plusSeconds(31536000))))
            throw new ResponseStatusException(BAD_REQUEST);
        var link=new Link(UUID.randomUUID(),room,request.type(),start,
            start==null ? now.plusSeconds(86400) : start.plusSeconds(3600),null);
        db.update("INSERT INTO meeting_links(id,room,kind,starts_at,expires_at) VALUES(?,?,?,?,?)",
            link.id(),room,request.type().name(),start==null?null:java.sql.Timestamp.from(start),
            java.sql.Timestamp.from(link.expiresAt()));
        return link;
    }

    private Link link(UUID key,String auth,boolean lock) {
        var links=db.query("SELECT * FROM meeting_links WHERE id=? AND expires_at>now()"+(lock?" FOR UPDATE":""),
            (r,i)->new Link(key,r.getObject("room",UUID.class),Call.Type.valueOf(r.getString("kind")),
                r.getTimestamp("starts_at")==null?null:r.getTimestamp("starts_at").toInstant(),
                r.getTimestamp("expires_at").toInstant(),r.getObject("call_id",UUID.class)),key);
        if(links.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        var link=links.getFirst();
        RoomAccess.require(chat,link.room(),auth);
        if(link.callId()!=null && !calls.get(link.callId()).isActive()) throw new ResponseStatusException(GONE);
        return link;
    }

    @GetMapping("/links/{key}")
    Link preview(@PathVariable UUID key,@RequestHeader("Authorization") String auth) {
        return link(key,auth,false);
    }

    @PostMapping("/links/{key}/join")
    @Transactional
    public Map<String,Object> enter(@PathVariable UUID key,@RequestHeader("Authorization") String auth) {
        var link=link(key,auth,true);
        if(link.startsAt()!=null && link.startsAt().isAfter(java.time.Instant.now()))
            throw new ResponseStatusException(CONFLICT,"Scheduled call has not started");
        if(link.callId()==null) {
            var call=start(link.room(),auth,new Start(link.type(),null));
            db.update("UPDATE meeting_links SET call_id=? WHERE id=?",call.id(),key);
            return Map.of("call",call,"host",true);
        }
        var ctx=context(Map.of("id",link.callId().toString()),auth);
        var joined=action(link.callId(),"join",ctx);
        return Map.of("call",joined,"host",calls.get(link.callId()).hostId()==ctx.user());
    }
    record Context(long group, long user, UUID room) {}

    private long account(String subject) {
        return db.queryForObject("""
            INSERT INTO demo_guests(display_name,session_key,subject) VALUES(left(?,48),gen_random_uuid(),?)
            ON CONFLICT(subject) DO UPDATE SET subject=excluded.subject RETURNING id
            """,Long.class,subject,subject);
    }

    @PostMapping("/rooms/{room}")
    @Transactional
    public Call start(@PathVariable UUID room,@RequestHeader("Authorization") String auth,@RequestBody Start input) {
        var access=RoomAccess.require(chat,room,auth);
        long group=db.queryForObject("""
            INSERT INTO demo_groups(title,invite,room) VALUES(?,gen_random_uuid(),?)
            ON CONFLICT(room) DO UPDATE SET room=excluded.room RETURNING id
            """,Long.class,room.toString(),room);
        var others=access.members().stream().filter(uid->!uid.equals(access.uid())).toList();
        if(others.isEmpty() || access.direct() && others.size()!=1) throw new ResponseStatusException(FORBIDDEN);
        if(input.invitees()!=null) {
            if(input.invitees().isEmpty() || !others.containsAll(input.invitees()) ||
                    input.invitees().size()>=CallService.MAX_PARTICIPANTS)
                throw new ResponseStatusException(BAD_REQUEST,"Choose up to 14 other members");
            others=List.copyOf(input.invitees());
        }
        Map<String,Long> ids=new HashMap<>();
        for(String uid:new TreeSet<>(access.members())) {
            if(access.direct() || uid.equals(access.uid())) {
                long id=account(uid);
                ids.put(uid,id);
                db.update("INSERT INTO demo_members VALUES(?,?) ON CONFLICT DO NOTHING",group,id);
            }
        }
        Call call=calls.start(group,ids.get(access.uid()),input.type(),access.direct()?ids.get(others.getFirst()):null);
        if(input.invitees()!=null)
            db.update("UPDATE call_rooms SET restricted=true WHERE id=?",call.id());
        for(String uid:others) db.update("INSERT INTO call_invites(call_id,recipient) VALUES(?,?)",call.id(),uid);
        return call;
    }

    @GetMapping("/rooms/{room}")
    public List<Call> history(@PathVariable UUID room,@RequestHeader("Authorization") String auth) {
        var access=RoomAccess.require(chat,room,auth);
        var groups=db.queryForList("SELECT id FROM demo_groups WHERE room=?",Long.class,room);
        return groups.isEmpty()?List.of():calls.history(groups.getFirst(),account(access.uid()));
    }

    @ModelAttribute("context")
    Context context(@PathVariable Map<String,String> path,@RequestHeader("Authorization") String auth) {
        if(!path.containsKey("id")) return null;
        var call=calls.get(UUID.fromString(path.get("id")));
        UUID room=db.queryForObject("SELECT room FROM demo_groups WHERE id=?",UUID.class,call.groupId());
        if(room==null) throw new ResponseStatusException(FORBIDDEN);
        var access=RoomAccess.require(chat,room,auth);
        var ids=db.queryForList("SELECT id FROM demo_guests WHERE subject=?",Long.class,access.uid());
        long user=ids.isEmpty()?account(access.uid()):ids.getFirst();
        if(call.recipientId()!=null && user!=call.hostId() && user!=call.recipientId())
            throw new ResponseStatusException(FORBIDDEN);
        if(user!=call.hostId() && Boolean.TRUE.equals(db.queryForObject("""
            SELECT restricted AND NOT EXISTS(
                SELECT FROM call_invites WHERE call_id=? AND recipient=?)
            FROM call_rooms WHERE id=?
            """,Boolean.class,call.id(),access.uid(),call.id()))) throw new ResponseStatusException(FORBIDDEN);
        return new Context(call.groupId(),user,room);
    }

    @GetMapping("/{id}")
    Map<String,Object> get(@PathVariable UUID id,@ModelAttribute("context") Context ctx) {
        var call=calls.get(id);
        var people=new HashMap<Long,String>();
        db.query("""
            SELECT DISTINCT g.id,g.subject FROM demo_guests g JOIN call_sessions s ON s.user_id=g.id
            WHERE s.call_id=? AND g.subject IS NOT NULL
            """,r->{people.put(r.getLong(1),r.getString(2));},id);
        return Map.of("room",ctx.room(),"call",call,"user",ctx.user(),"people",people,
            "restricted",db.queryForObject("SELECT restricted FROM call_rooms WHERE id=?",Boolean.class,id),
            "invited",db.queryForList("SELECT recipient FROM call_invites WHERE call_id=?",String.class,id));
    }

    @PostMapping("/{id}/{action:join|leave|end|decline|token|heartbeat}")
    Object action(@PathVariable UUID id,@PathVariable String action,@ModelAttribute("context") Context ctx) {
        long user=ctx.user();
        return switch(action) {
            case "join" -> {
                db.update("INSERT INTO demo_members VALUES(?,?) ON CONFLICT DO NOTHING",ctx.group(),user);
                yield calls.join(id,user);
            }
            case "leave" -> calls.leave(id,user);
            case "end" -> calls.end(id,user);
            case "decline" -> calls.decline(id,user);
            case "token" -> org.springframework.http.ResponseEntity.ok()
                .cacheControl(org.springframework.http.CacheControl.noStore()).body(calls.token(id,user));
            case "heartbeat" -> { calls.heartbeat(id,user); yield null; }
            default -> throw new ResponseStatusException(NOT_FOUND);
        };
    }

    @PatchMapping("/{id}/mute")
    Call mute(@PathVariable UUID id,@ModelAttribute("context") Context ctx,@RequestBody CallController.MuteRequest input) {
        if(input.muted()==null) throw new ResponseStatusException(BAD_REQUEST);
        return calls.mute(id,ctx.user(),input.muted());
    }
}
