package com.circleup.calls;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

// Local adapter only. Replace with shared Identity and Group services when connected.
@Service
public class DemoDirectory {
    @org.springframework.beans.factory.annotation.Value("${circleup.members}")
    private boolean memberMode;
    private final JdbcTemplate db;
    public DemoDirectory(JdbcTemplate db) { this.db = db; }
    public record Guest(long id, String name, UUID token) {}
    public record Group(long id, String name, UUID invite) {}

    private String label(String value, int max) {
        if (value == null || value.isBlank() || value.strip().length()>max ||
                value.chars().anyMatch(Character::isISOControl))
            throw new ResponseStatusException(BAD_REQUEST,"Enter a name of 1 to "+max+" characters");
        return value.strip();
    }

    public Guest register(String input) {
        String name = label(input,48);
        UUID key = UUID.randomUUID();
        long id = db.queryForObject("INSERT INTO demo_guests(display_name,session_key) VALUES (?,?) RETURNING id",
                Long.class,name,key);
        return new Guest(id,name,key);
    }

    public long identify(String auth) {
        if (auth != null && auth.startsWith("Bearer ")) {
            try {
                UUID token = UUID.fromString(auth.substring(7));
                var ids = db.queryForList(memberMode ? "SELECT member_id FROM circle_sessions WHERE token=? AND expires_at>now()" : "SELECT id FROM demo_guests WHERE session_key=? AND expires_at>now()",Long.class,token);
                if (!ids.isEmpty()) return ids.getFirst();
            } catch (IllegalArgumentException ignored) { }
        }
        throw new ResponseStatusException(UNAUTHORIZED,"Your session expired. Sign in again.");
    }

    public void requireMember(long user, long group) {
        if (!Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM demo_members WHERE guest_id=? AND group_id=?)",
                Boolean.class,user,group))) throw new ResponseStatusException(FORBIDDEN,"Join this group with an invite first");
    }

    public void requireCallMember(long user, UUID id) {
        var groups = db.queryForList("SELECT group_id FROM call_rooms WHERE id=?",Long.class,id);
        if(groups.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"Call not found");
        requireMember(user,groups.getFirst());
        if (Boolean.TRUE.equals(db.queryForObject(
                "SELECT recipient_id IS NOT NULL AND recipient_id<>? AND host_id<>? FROM call_rooms WHERE id=?",
                Boolean.class,user,user,id))) throw new ResponseStatusException(FORBIDDEN,"Private call");
    }

    @Transactional
    public Group create(long user,String input) {
        String title = label(input,64);
        UUID invite = UUID.randomUUID();
        // Skip numeric groups used by the earlier version to keep their history private.
        long id;
        do {
            id = db.queryForObject("SELECT nextval(pg_get_serial_sequence('demo_groups','id'))",Long.class);
        } while (Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM call_rooms WHERE group_id=?)",Boolean.class,id)));
        db.update("INSERT INTO demo_groups(id,title,invite) VALUES (?,?,?)",id,title,invite);
        return join(user,invite);
    }

    @Transactional
    public Group join(long user, UUID invite) {
        if (invite==null) throw new ResponseStatusException(BAD_REQUEST,"Enter an invite code");
        var groups=db.query("SELECT id,title FROM demo_groups WHERE invite=?",
                (r,i)->new Group(r.getLong(1),r.getString(2),invite),invite);
        if (groups.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"Unknown invitation");
        Group g = groups.getFirst();
        db.update("INSERT INTO demo_members(group_id,guest_id) VALUES (?,?) ON CONFLICT DO NOTHING",g.id(),user);
        return g;
    }

    public List<Group> groups(long user) {
        return db.query("""
                SELECT g.id,g.title,g.invite FROM demo_groups g JOIN demo_members m ON g.id=m.group_id
                WHERE m.guest_id=? ORDER BY g.id DESC
                """,(r,i)->new Group(r.getLong(1),r.getString(2),r.getObject(3,UUID.class)),user);
    }

    public Map<Long,String> names(long user,long group) {
        requireMember(user,group);
        Map<Long,String> names=new TreeMap<>();
        db.query("""
                SELECT g.id,g.display_name FROM demo_guests g JOIN demo_members m ON g.id=m.guest_id
                WHERE m.group_id=?
                """, r->{ names.put(r.getLong(1),r.getString(2)); },group);
        return names;
    }
}
