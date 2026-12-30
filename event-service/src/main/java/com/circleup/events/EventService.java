package com.circleup.events;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
@Transactional
public class EventService {
    private final JdbcTemplate db;
    public EventService(JdbcTemplate db) { this.db = db; }

    private static final String SELECT = """
        SELECT e.*, (SELECT count(*) FROM event_participants p
          WHERE p.event_id=e.id AND response='GOING') AS going,
          ARRAY(SELECT round(extract(epoch from (e.starts_at-r.due_at))/60)::int
           FROM event_reminders r WHERE r.event_id=e.id ORDER BY r.due_at) AS minutes,
          (SELECT count(*) FROM event_participants w WHERE w.event_id=e.id AND response='WAITLISTED') AS waiting
        FROM events e WHERE e.group_id=?
        """;
    private static final RowMapper<Event> MAP = (r,n) -> {
        var minutes = Arrays.asList((Integer[]) r.getArray("minutes").getArray());
        var deadline = r.getTimestamp("deadline");
        return new Event(
        r.getObject("id", UUID.class), r.getString("group_id"), r.getString("organizer"),
        r.getString("title"), r.getString("description"), r.getString("venue"),
        r.getTimestamp("starts_at").toInstant(), r.getTimestamp("ends_at").toInstant(),
        r.getInt("capacity"), r.getBoolean("cancelled"), r.getInt("going"),
        minutes.isEmpty()?null:minutes.getFirst(),minutes,deadline==null?null:deadline.toInstant(),
        r.getString("cancellation_reason"),r.getObject("series_id",UUID.class),r.getObject("occurrence",Integer.class),
        r.getString("frequency"),r.getInt("waiting"));
    };

    public List<Event> list(String group, String status, int page, String q, Instant from, Instant to, String user,String path) {
        String filter = switch (status) {
            case "ALL" -> "";
            case "UPCOMING" -> " AND NOT cancelled AND starts_at>now()";
            case "ONGOING" -> " AND NOT cancelled AND starts_at<=now() AND ends_at>now()";
            case "COMPLETED" -> " AND NOT cancelled AND ends_at<=now()";
            case "CANCELLED" -> " AND cancelled";
            default -> throw new ResponseStatusException(BAD_REQUEST,"Unknown status");
        };
        if (page < 0) throw new ResponseStatusException(BAD_REQUEST,"Invalid page");
        if (from!=null && to!=null && !from.isBefore(to))
            throw new ResponseStatusException(BAD_REQUEST,"Choose an end date after the start");
        List<Object> args=new ArrayList<>();
        args.add(group);
        if (!q.isBlank()) { filter+=" AND strpos(lower(title),lower(?))>0"; args.add(q.strip()); }
        if (from!=null) { filter+=" AND starts_at>=?"; args.add(Timestamp.from(from)); }
        if (to!=null) { filter+=" AND starts_at<?"; args.add(Timestamp.from(to)); }
        if (path.endsWith("/mine/created")) { filter+=" AND organizer=?"; args.add(user); }
        if (path.endsWith("/mine/attending")) {
            filter+=" AND NOT cancelled AND EXISTS(SELECT FROM event_participants a WHERE a.event_id=e.id AND a.user_id=? AND a.response='GOING')";
            args.add(user);
        }
        args.add(page*50L);
        return db.query(SELECT+filter+" ORDER BY starts_at,id LIMIT 50 OFFSET ?",MAP,args.toArray());
    }

    public Event get(String group, UUID id) {
        return db.query(SELECT + " AND id=?", MAP, group, id).stream().findFirst()
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND,"Event not found"));
    }

    // Serialize all attendance changes, including capacity edits, on the parent row.
    private Event lock(String group, UUID id, String owner) {
        db.queryForList("SELECT id FROM events WHERE group_id=? AND id=? FOR UPDATE", group, id);
        Event e = get(group,id);
        if (owner != null && !owner.equals(e.organizer()))
            throw new ResponseStatusException(FORBIDDEN,"Organizer only");
        if (!e.getStatus().equals("UPCOMING"))
            throw new ResponseStatusException(CONFLICT,"Event no longer open");
        return e;
    }

    public Event save(String group, String user, UUID id, EventRequest req) {
        if (!req.endsAt().isAfter(req.startsAt()))
            throw new ResponseStatusException(BAD_REQUEST,"End must follow start");
        if (req.startsAt().isAfter(Instant.parse("9999-01-01T00:00:00Z")) ||
            req.endsAt().isAfter(Instant.parse("9999-01-01T00:00:00Z")))
            throw new ResponseStatusException(BAD_REQUEST,"Date out of range");
        if (req.deadline()!=null && req.deadline().isAfter(req.startsAt()))
            throw new ResponseStatusException(BAD_REQUEST,"RSVP deadline must be at or before the start");
        int count=req.occurrences()==null?1:req.occurrences();
        if ((count>1)!=(req.frequency()!=null) || (id!=null && count>1))
            throw new ResponseStatusException(BAD_REQUEST,"Set a frequency and 2–52 occurrences only when creating a series");
        Set<Integer> offsets=new LinkedHashSet<>();
        if (req.reminders()!=null) offsets.addAll(req.reminders());
        if (req.reminderMinutes()!=null) offsets.add(req.reminderMinutes());
        if (offsets.size()>10) throw new ResponseStatusException(BAD_REQUEST,"Maximum 10 reminders");
        ZoneId zone;
        try { zone=ZoneId.of(req.timeZone()==null?"UTC":req.timeZone()); }
        catch(DateTimeException e) { throw new ResponseStatusException(BAD_REQUEST,"Invalid time zone"); }
        UUID series=count>1?UUID.randomUUID():null;
        Event first=null;
        for (int i=0;i<count;i++) {
            var base=req.startsAt().atZone(zone);
            Instant start=i==0?req.startsAt():switch(req.frequency()) {
                case "DAILY" -> base.plusDays(i).toInstant();
                case "WEEKLY" -> base.plusWeeks(i).toInstant();
                default -> base.plusMonths(i).toInstant();
            };
            Duration shift=Duration.between(req.startsAt(),start);
            Instant end=req.endsAt().plus(shift);
            Instant deadline=req.deadline()==null?null:req.deadline().plus(shift);
            Event saved=occurrence(group,user,id,req,series,i+1,start,end,deadline,offsets);
            if(first==null) first=saved;
        }
        return first;
    }

    private Event occurrence(String group,String user,UUID id,EventRequest req,UUID series,int position,
                             Instant start,Instant end,Instant deadline,Set<Integer> offsets) {
        boolean creating=id==null;
        if (creating) {
            id = UUID.randomUUID();
            db.update("""
                INSERT INTO events(id,group_id,organizer,title,description,venue,starts_at,ends_at,capacity)
                VALUES(?,?,?,?,?,?,?,?,?)
                """, id,group,user,req.title().strip(),req.description(),req.venue(),
                Timestamp.from(start),Timestamp.from(end),req.capacity());
            db.update("INSERT INTO event_participants(event_id,user_id,response) VALUES(?,?,'GOING')",id,user);
        } else {
            Event old = lock(group,id,user);
            if (old.going() > req.capacity())
                throw new ResponseStatusException(CONFLICT,"Capacity below attendance");
            db.update("""
                UPDATE events SET deadline=NULL,title=?,description=?,venue=?,starts_at=?,ends_at=?,capacity=?,updated_at=now()
                WHERE id=?
                """,req.title().strip(),req.description(),req.venue(),Timestamp.from(req.startsAt()),
                Timestamp.from(req.endsAt()),req.capacity(),id);
        }
        if (creating && series!=null)
            db.update("UPDATE events SET series_id=?,occurrence=?,frequency=? WHERE id=?",series,position,req.frequency(),id);
        db.update("UPDATE events SET deadline=? WHERE id=?",deadline==null?null:Timestamp.from(deadline),id);
        List<Timestamp> due=offsets.stream().map(n->Timestamp.from(start.minusSeconds(60L*n).truncatedTo(java.time.temporal.ChronoUnit.MICROS))).toList();
        for (Timestamp old:db.queryForList("SELECT due_at FROM event_reminders WHERE event_id=?",Timestamp.class,id))
            if (!due.contains(old)) db.update("DELETE FROM event_reminders WHERE event_id=? AND due_at=?",id,old);
        for (var t:due) db.update("INSERT INTO event_reminders(event_id,due_at) VALUES(?,?) ON CONFLICT DO NOTHING",id,t);
        if (!creating) promote(group,id);
        recordChange(id,user,creating?"Created":"Edited");
        queue(id,creating ? "EventCreated" : "EventUpdated",user,null);
        return get(group,id);
    }

    public Event cancel(String group, UUID id, String user, String reason) {
        lock(group,id,user);
        db.update("UPDATE events SET cancelled=true,cancellation_reason=?,updated_at=now() WHERE id=?",reason,id);
        db.update("DELETE FROM event_reminders WHERE event_id=?",id);
        recordChange(id,user,"Cancelled");
        queue(id,"EventCancelled",user,null);
        return get(group,id);
    }

    public Event respond(String group, UUID id, String user, String response) {
        Event event = lock(group,id,null);
        if (event.deadline()!=null && !Instant.now().isBefore(event.deadline()))
            throw new ResponseStatusException(CONFLICT,"RSVP deadline has passed");
        if ("WAITLISTED".equals(response) && event.going()<event.capacity())
            throw new ResponseStatusException(CONFLICT,"Seats available. Choose Going");
        var previous = db.queryForList("SELECT response FROM event_participants WHERE event_id=? AND user_id=?",
                                      String.class,id,user);
        if (previous.contains(response)) return event;
        if ("WAITLISTED".equals(response) && previous.contains("GOING"))
            throw new ResponseStatusException(CONFLICT,"Already attending");
        if ("GOING".equals(response) && event.going() >= event.capacity())
            throw new ResponseStatusException(CONFLICT,"Event full");
        db.update("""
            INSERT INTO event_participants(event_id,user_id,response) VALUES(?,?,?)
            ON CONFLICT(event_id,user_id) DO UPDATE SET response=excluded.response,responded_at=now()
            """,id,user,response);
        db.update("UPDATE event_participants SET ticket=CASE WHEN response='WAITLISTED' THEN nextval('line_number') END WHERE event_id=? AND user_id=?",id,user);
        queue(id,"RsvpChanged",user,response);
        if(previous.contains("GOING")) promote(group,id);
        return get(group,id);
    }

    public List<Map<String,Object>> participants(String group, UUID id) {
        get(group,id);
        return db.queryForList("""
            SELECT user_id AS "userId",response,responded_at AS "respondedAt"
            FROM event_participants WHERE event_id=? ORDER BY ticket NULLS FIRST,user_id
            """,id);
    }

    private void queue(UUID id, String kind, String actor, String response) {
        db.update("""
            INSERT INTO event_outbox(id,event_id,kind,payload)
            SELECT ?,id,?,jsonb_build_object('groupId',group_id,'eventId',id,'title',title,
              'startsAt',starts_at,'actor',?::text,'response',?::text,'organizer',organizer)
            FROM events WHERE id=?
            """,UUID.randomUUID(),kind,actor,response,id);
    }

    private void promote(String group,UUID id) {
        Event e=get(group,id);
        if (e.deadline()!=null && !Instant.now().isBefore(e.deadline())) return;
        var people=db.queryForList("""
            SELECT user_id FROM event_participants WHERE event_id=? AND response='WAITLISTED'
            ORDER BY ticket LIMIT ?
            """,String.class,id,e.capacity()-e.going());
        for(String person:people) {
            db.update("UPDATE event_participants SET response='GOING',ticket=NULL,responded_at=now() WHERE event_id=? AND user_id=?",id,person);
            queue(id,"WaitlistPromoted",person,"GOING");
        }
    }

    private void recordChange(UUID id,String user,String action) {
        db.update("""
            INSERT INTO event_history(event_id,actor,action,snapshot)
            SELECT id,?,?,to_jsonb(e)||jsonb_build_object('reminders',ARRAY(
              SELECT due_at FROM event_reminders WHERE event_id=e.id ORDER BY due_at))
            FROM events e WHERE id=?
            """,user,action,id);
    }

    public List<Map<String,Object>> history(String group,UUID id) {
        get(group,id);
        return db.queryForList("""
            SELECT action,actor,snapshot::text AS snapshot,changed_at AS "changedAt"
            FROM event_history WHERE event_id=? ORDER BY revision DESC
            """,id);
    }

    public List<Map<String,Object>> schedule(String group,UUID id) {
        get(group,id);
        return db.queryForList("""
            SELECT r.due_at AS "dueAt",r.queued_at AS "queuedAt",o.id AS "messageId",
                o.published_at AS "publishedAt",o.attempts,o.kafka_offset AS "kafkaOffset",o.kafka_partition AS "kafkaPartition",
                o.suppressed_at AS "suppressedAt",o.last_error AS "lastError"
            FROM event_reminders r LEFT JOIN LATERAL (
                SELECT * FROM event_outbox b WHERE b.event_id=r.event_id AND b.due_at=r.due_at
                AND b.kind='ReminderDue' AND b.created_at>=r.queued_at ORDER BY b.created_at DESC LIMIT 1
            ) o ON true WHERE r.event_id=? ORDER BY r.due_at
            """,id);
    }

    @Scheduled(fixedDelayString="${circle.reminder-ms:1000}")
    public void reminders() {
        var rows=db.queryForList("""
            SELECT e.id,r.due_at FROM events e JOIN event_reminders r ON e.id=r.event_id
            WHERE r.queued_at IS NULL AND r.due_at<=now() AND e.starts_at>now() AND NOT e.cancelled
            ORDER BY r.due_at LIMIT 100 FOR UPDATE OF e,r SKIP LOCKED
            """);
        for (var row:rows) {
            UUID id=(UUID)row.get("id");
            db.update("UPDATE event_reminders SET queued_at=now() WHERE event_id=? AND due_at=?",id,row.get("due_at"));
            UUID messageId=UUID.randomUUID();
            db.update("""
                INSERT INTO event_outbox(id,event_id,kind,due_at,payload)
                SELECT ?,e.id,'ReminderDue',?::timestamptz,jsonb_build_object(
                  -- Keep the guest invitation out of the notification and push payload.
                  -- The authenticated client resolves the venue via the current event.
                  'messageId',CASE WHEN e.title IN ('Voice call','Video call')
                    AND e.venue ~ '[?]meeting=[0-9a-f-]{36}$' AND e.group_id ~ '^[0-9a-f-]{36}$'
                    THEN 'meeting:'||e.group_id||':'||e.id||':' ELSE '' END || ?::uuid::text,
                  'type','ReminderDue','version',1,
                  'eventId',e.id,'groupId',e.group_id,'title',e.title,'startsAt',e.starts_at,
                  'dueAt',?::timestamptz,'organizer',e.organizer,
                  'attendeeIds',ARRAY(SELECT user_id FROM event_participants
                    WHERE event_id=e.id AND response='GOING' ORDER BY user_id))
                FROM events e WHERE e.id=?
                """,messageId,row.get("due_at"),messageId,row.get("due_at"),id);
        }
    }
}
