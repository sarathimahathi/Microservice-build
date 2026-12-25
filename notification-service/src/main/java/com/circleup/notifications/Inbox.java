package com.circleup.notifications;

import jakarta.validation.*;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

enum Category { CALL, CHAT, EVENT, GROUP, EXPENSE, LOCATION, SYSTEM, MEDIA }
record Message(@NotBlank @Size(max=150) String eventId,
               @NotBlank @Size(max=128) String recipient,
               @NotNull Category category,
               @NotBlank @Size(max=140) String title,
               @NotBlank @Size(max=1000) String body) {}
record Preference(@NotNull Boolean enabled, @NotNull Boolean pushEnabled, Instant mutedUntil) {
    boolean active() { return enabled && (mutedUntil == null || !mutedUntil.isAfter(Instant.now())); }
}
record Notice(UUID id, String eventId, Category category, String title, String body,
              Instant createdAt, Instant readAt) {}
record Arrival(String recipient, Notice notice) {}
record Receipt(String status, UUID id) {}

@Service
class Inbox {
    private final JdbcTemplate db;
    public JdbcTemplate jdbc() { return db; }
    private final Validator validator;
    private final ApplicationEventPublisher events;
    private final boolean push;
    private static final RowMapper<Notice> ROW = (rs, i) -> {
        var read = rs.getTimestamp("read_at");
        return new Notice(rs.getObject("id",UUID.class),rs.getString("event_id"),
            Category.valueOf(rs.getString("category")),rs.getString("title"),rs.getString("body"),
            rs.getTimestamp("created_at").toInstant(),read == null ? null : read.toInstant());
    };

    Inbox(JdbcTemplate db, Validator validator, ApplicationEventPublisher events, @Value("${app.fcm}") boolean push) {
        this.db=db;
        this.validator=validator;
        this.events=events;
        this.push=push;
    }

    @Transactional
    public Receipt accept(Message m) {
        if (m == null || !validator.validate(m).isEmpty()) throw new IllegalArgumentException("Invalid notification");
        var pref = preference(m.recipient(),m.category());
        if (!pref.active()) return new Receipt("MUTED",null);
        UUID id=UUID.randomUUID();
        int inserted=db.update("""
            INSERT INTO inbox(id,recipient,event_id,category,title,body)
            VALUES (?,?,?,?,?,?) ON CONFLICT DO NOTHING
            """,id,m.recipient(),m.eventId(),m.category().name(),m.title(),m.body());
        if (inserted==0) return new Receipt("DUPLICATE",db.queryForObject(
            "SELECT id FROM inbox WHERE recipient=? AND event_id=?",UUID.class,m.recipient(),m.eventId()));
        if (push && pref.pushEnabled()) {
            for (String token:db.queryForList("SELECT token FROM devices WHERE recipient=? FOR UPDATE",String.class,m.recipient()))
                db.update("INSERT INTO deliveries(id,notice,token) VALUES(?,?,?)",UUID.randomUUID(),id,token);
        }
        events.publishEvent(new Arrival(m.recipient(),one(m.recipient(),id)));
        return new Receipt("CREATED",id);
    }

    long unreadCount(String user) {
        return db.queryForObject("SELECT COUNT(*) FROM inbox WHERE recipient=? AND deleted=false AND read_at IS NULL",
            Long.class,user);
    }

    Notice one(String user,UUID id) {
        return db.query("SELECT * FROM inbox WHERE recipient=? AND id=? AND deleted=false",ROW,user,id)
            .stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }

    List<Notice> list(String user, boolean unread, int limit, int offset) {
        if(limit<1 || limit>100 || offset<0) throw new ResponseStatusException(BAD_REQUEST);
        return db.query("SELECT * FROM inbox WHERE recipient=? AND deleted=false "+
            (unread?"AND read_at IS NULL ":"")+"ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",ROW,user,limit,offset);
    }

    Preference preference(String user,Category category) {
        return db.query("SELECT * FROM preferences WHERE recipient=? AND category=?",(rs,i)->{
            var until=rs.getTimestamp("muted_until");
            return new Preference(rs.getBoolean("enabled"),rs.getBoolean("push_enabled"),
                until==null ? null : until.toInstant());
        },user,category.name()).stream().findFirst().orElse(new Preference(true,true,null));
    }

    @Transactional
    public void set(String user,Category category,Preference p) {
        db.update("INSERT INTO preferences(recipient,category,enabled,push_enabled) VALUES(?,?,true,true) ON CONFLICT DO NOTHING",user,category.name());
        db.update("UPDATE preferences SET enabled=?,push_enabled=?,muted_until=? WHERE recipient=? AND category=?",
            p.enabled(),p.pushEnabled(),p.mutedUntil()==null?null:p.mutedUntil().atOffset(ZoneOffset.UTC),user,category.name());
    }
}
