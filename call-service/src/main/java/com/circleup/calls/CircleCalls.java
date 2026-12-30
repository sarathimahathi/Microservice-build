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
    @Value("${GROUP_SERVICE_BASE_URL:http://groups:8082}")
    private String groups;
    @org.springframework.beans.factory.annotation.Autowired
    private CallRepository repo;

    CircleCalls(JdbcTemplate db, CallService calls, @Value("${CHAT_URL}") String chat) {
        this.db=db;
        this.calls=calls;
        this.chat=chat;
    }

    record Start(Call.Type type, Set<String> invitees) {}
    record LinkRequest(Call.Type type, java.time.Instant startsAt, boolean allowGuests) {}
    record Link(UUID id, UUID room, Call.Type type, java.time.Instant startsAt,
                java.time.Instant expiresAt, UUID callId) {}

    @PostMapping("/rooms/{room}/links")
    @Transactional
    Link createLink(@PathVariable UUID room,@RequestHeader("Authorization") String auth,
                    @RequestBody LinkRequest request) {
        var access=RoomAccess.require(chat,room,auth);
        var now=java.time.Instant.now();
        var start=request.startsAt();
        if(request.type()==null || start!=null && (start.isBefore(now) || start.isAfter(now.plusSeconds(31536000))))
            throw new ResponseStatusException(BAD_REQUEST);
        var link=new Link(UUID.randomUUID(),room,request.type(),start,
            start==null ? now.plusSeconds(86400) : start.plusSeconds(3600),null);
        boolean share=request.allowGuests() && !access.direct();
        db.update("INSERT INTO meeting_links(id,room,kind,starts_at,expires_at,guest_issuer) VALUES(?,?,?,?,?,?)",
            link.id(),room,request.type().name(),start==null?null:java.sql.Timestamp.from(start),
            java.sql.Timestamp.from(link.expiresAt()),share?access.uid():null);
        if(start!=null && access.direct()) {
            db.update("INSERT INTO direct_reminders VALUES(?,?,?)",link.id(),
                access.members().toArray(String[]::new),java.sql.Timestamp.from(start.minusSeconds(60)));
        }
        return link;
    }

    // An ordinary call ID is visible in history. Never use it as a guest credential.
    @PostMapping("/{id}/links")
    @Transactional
    public Link shareLive(@PathVariable UUID id,@ModelAttribute("context") Context ctx,
                          @RequestHeader("Authorization") String auth) {
        var access=RoomAccess.require(chat,ctx.room(),auth);
        var call=repo.load(id,true);
        if (!call.isActive()) throw new ResponseStatusException(GONE);
        if (access.direct() || !call.mutedByUser().containsKey(ctx.user())
                || Boolean.TRUE.equals(db.queryForObject("SELECT restricted FROM call_rooms WHERE id=?",Boolean.class,id)))
            throw new ResponseStatusException(FORBIDDEN);
        var key=UUID.randomUUID();
        var expiry=java.time.Instant.now().plusSeconds(86400);
        db.update("INSERT INTO meeting_links(id,room,kind,expires_at,call_id,guest_issuer) VALUES(?,?,?,?,?,?)",
            key,ctx.room(),call.type().name(),java.sql.Timestamp.from(expiry),id,access.uid());
        return new Link(key,ctx.room(),call.type(),null,expiry,id);
    }

    private String issuer(Link link) {
        return db.queryForObject("SELECT guest_issuer FROM meeting_links WHERE id=?",String.class,link.id());
    }

    private Link link(UUID key,String auth,boolean lock) {
        var links=db.query("SELECT * FROM meeting_links WHERE id=? AND expires_at>now()"+(lock?" FOR UPDATE":""),
            (r,i)->new Link(key,r.getObject("room",UUID.class),Call.Type.valueOf(r.getString("kind")),
                r.getTimestamp("starts_at")==null?null:r.getTimestamp("starts_at").toInstant(),
                r.getTimestamp("expires_at").toInstant(),r.getObject("call_id",UUID.class)),key);
        if(links.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        var link=links.getFirst();
        if (issuer(link)!=null) RoomAccess.subject(groups,auth);
        else RoomAccess.require(chat,link.room(),auth);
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
        if(issuer(link)!=null) {
            try {
                RoomAccess.require(chat,link.room(),auth);
            } catch(ResponseStatusException ex) {
                if(ex.getStatusCode().value()!=403) throw ex;
                return enterGuest(link,RoomAccess.subject(groups,auth));
            }
        }
        if(link.callId()==null) {
            var call=startRoom(link.room(),auth,new Start(link.type(),null),issuer(link)!=null);
            db.update("UPDATE meeting_links SET call_id=? WHERE id=?",call.id(),key);
            return Map.of("call",call,"host",true);
        }
        var ctx=context(Map.of("id",link.callId().toString()),auth);
        var joined=action(link.callId(),"join",ctx);
        return Map.of("call",joined,"host",calls.get(link.callId()).hostId()==ctx.user());
    }

    private Map<String,Object> enterGuest(Link link,String subject) {
        long user=account(subject);
        Call call;
        if (link.callId()==null) {
            call=calls.startLinkedCall(callGroup(link.room()),user,link.type());
            db.update("UPDATE meeting_links SET call_id=? WHERE id=?",call.id(),link.id());
            db.update("INSERT INTO call_invites(call_id,recipient) VALUES(?,?)",call.id(),issuer(link));
        } else {
            call=calls.joinLinkedCall(link.callId(),user);
        }
        db.update("UPDATE call_sessions SET link_guest=true WHERE call_id=? AND user_id=? AND left_at IS NULL",
            call.id(),user);
        return Map.of("call",call,"host",call.hostId()==user,"guest",true);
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
        return startRoom(room,auth,input,false);
    }
    private long callGroup(UUID room) {
        return db.queryForObject("""
            INSERT INTO demo_groups(title,invite,room) VALUES(?,gen_random_uuid(),?)
            ON CONFLICT(room) DO UPDATE SET room=excluded.room RETURNING id
            """,Long.class,room.toString(),room);
    }
    private Call startRoom(UUID room,String auth,Start input,boolean shareable) {
        var access=RoomAccess.require(chat,room,auth);
        long group=callGroup(room);
        var others=access.members().stream().filter(uid->!uid.equals(access.uid())).toList();
        if((others.isEmpty() && !shareable) || access.direct() && others.size()!=1) throw new ResponseStatusException(FORBIDDEN);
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

    record Recent(UUID id, String type, java.time.Instant startedAt, java.time.Instant answeredAt,
                  java.time.Instant endedAt, String outcome, boolean outgoing, boolean joined) {}

    @GetMapping("/rooms/{room}/recent")
    List<Recent> recent(@PathVariable UUID room,@RequestHeader("Authorization") String auth) {
        var access=RoomAccess.require(chat,room,auth);
        return db.query("""
            SELECT r.*, host.subject=? AS outgoing, EXISTS (
                SELECT FROM call_sessions s JOIN demo_guests u ON u.id=s.user_id
                WHERE s.call_id=r.id AND NOT s.pending AND u.subject=?
            ) AS joined
            FROM call_rooms r JOIN demo_groups g ON g.id=r.group_id
            JOIN demo_guests host ON host.id=r.host_id
            WHERE g.room=? AND (host.subject=? OR EXISTS (
                SELECT FROM call_invites i WHERE i.call_id=r.id AND i.recipient=?
            ) OR (NOT r.restricted AND r.recipient_id IS NULL))
            ORDER BY r.started_at DESC LIMIT 100
            """,(rs,n)->new Recent(rs.getObject("id",UUID.class),rs.getString("kind"),
                rs.getTimestamp("started_at").toInstant(),
                Optional.ofNullable(rs.getTimestamp("answered_at")).map(java.sql.Timestamp::toInstant).orElse(null),
                Optional.ofNullable(rs.getTimestamp("ended_at")).map(java.sql.Timestamp::toInstant).orElse(null),
                rs.getString("outcome"),rs.getBoolean("outgoing"),rs.getBoolean("joined")),
            access.uid(),access.uid(),room,access.uid(),access.uid());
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
        RoomAccess access;
        try {
            access=RoomAccess.require(chat,room,auth);
        } catch(ResponseStatusException ex) {
            if(ex.getStatusCode().value()!=403 || !call.isActive()) throw ex;
            String subject=RoomAccess.subject(groups,auth);
            var guests=db.queryForList("SELECT id FROM demo_guests WHERE subject=?",Long.class,subject);
            if(guests.isEmpty() || !repo.linkGuest(call.id(),guests.getFirst())) throw ex;
            return new Context(call.groupId(),guests.getFirst(),room);
        }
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
        if (repo.linkGuest(id,ctx.user()))
            return Map.of("room",ctx.room(),"call",call,"user",ctx.user(),"people",Map.of(),
                "restricted",false,"invited",List.of());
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
                if (repo.linkGuest(id,user)) throw new ResponseStatusException(FORBIDDEN);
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
