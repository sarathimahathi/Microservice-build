package com.circleup.calls;

import java.sql.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Repository
public class CallRepository {
    private final JdbcTemplate db;
    JdbcTemplate db() { return db; }
    CallRepository(JdbcTemplate db) { this.db = db; }

    Call load(UUID id, boolean lock) {
        String sql = "SELECT r.*, CASE WHEN recipient_id IS NOT NULL THEN 2 ELSE coalesce((SELECT participant_limit FROM call_policy p WHERE p.group_id=r.group_id),15) END capacity FROM call_rooms r WHERE id=?" + (lock ? " FOR UPDATE" : "");
        var rows = db.query(sql, (rs, i) -> {
            Timestamp end = rs.getTimestamp("ended_at");
            return new Call(id, rs.getLong("group_id"), rs.getLong("host_id"),
                    Call.Type.valueOf(rs.getString("kind")), rs.getTimestamp("started_at").toInstant(),
                    end == null ? null : end.toInstant(), Map.of(), rs.getObject("recipient_id",Long.class),
                    Optional.ofNullable(rs.getTimestamp("answered_at")).map(Timestamp::toInstant).orElse(null),
                    rs.getString("outcome"),rs.getInt("capacity"));
        }, id);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "Call not found");
        Call c = rows.getFirst();
        Map<Long,Boolean> participants = new HashMap<>();
        db.query("SELECT user_id,muted FROM call_sessions WHERE NOT pending AND call_id=? AND left_at IS NULL",
                rs -> { participants.put(rs.getLong(1), rs.getBoolean(2)); }, id);
        return new Call(id,c.groupId(),c.hostId(),c.type(),c.startedAt(),c.endedAt(),participants,c.recipientId(),c.answeredAt(),c.outcome(),c.capacity());
    }

    void add(UUID id, long user, boolean pending) {
        // The partial unique index arbitrates simultaneous start/join requests across rooms.
        int inserted=db.update("""
                INSERT INTO call_sessions(call_id,user_id,pending) VALUES (?,?,?)
                ON CONFLICT (user_id) WHERE left_at IS NULL DO NOTHING
                """,id,user,pending);
        if (inserted==0) {
            if(pending) throw new ResponseStatusException(CONFLICT,"This member is busy");
            var names=db.queryForList("""
                    SELECT g.title FROM call_sessions s JOIN call_rooms r ON r.id=s.call_id
                    JOIN demo_groups g ON g.id=r.group_id WHERE s.user_id=? AND s.left_at IS NULL
                    """,String.class,user);
            String group=names.isEmpty()?"another group":names.getFirst();
            throw new ResponseStatusException(CONFLICT,"You’re already in a call in "+group+". Leave that call before joining another.");
        }
    }

    boolean hasMedia(UUID id, Long user) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM call_sessions WHERE call_id=? AND media_seen IS NOT NULL
            AND left_at IS NULL AND (CAST(? AS bigint) IS NULL OR user_id=?))
            """, Boolean.class,id,user,user));
    }

    boolean linkGuest(UUID id, long user) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT FROM call_sessions WHERE call_id=? AND user_id=?
                AND link_guest AND left_at IS NULL AND NOT pending)
            """,Boolean.class,id,user));
    }

    boolean openGuestLink(UUID id) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT FROM meeting_links WHERE call_id=? AND guest_issuer IS NOT NULL
                AND expires_at>now())
            """,Boolean.class,id));
    }

    void close(UUID id, Long user) {
        if (user == null) {
            db.update("UPDATE call_rooms SET ended_at=clock_timestamp() WHERE id=?",id);
            db.update("UPDATE call_sessions SET left_at=clock_timestamp() WHERE call_id=? AND left_at IS NULL",id);
        } else {
            db.update("UPDATE call_sessions SET left_at=clock_timestamp() WHERE call_id=? AND user_id=? AND left_at IS NULL",id,user);
        }
    }
}
