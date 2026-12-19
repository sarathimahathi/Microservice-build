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
        String sql = "SELECT * FROM call_rooms WHERE id=?" + (lock ? " FOR UPDATE" : "");
        var rows = db.query(sql, (rs, i) -> {
            Timestamp end = rs.getTimestamp("ended_at");
            return new Call(id, rs.getLong("group_id"), rs.getLong("host_id"),
                    Call.Type.valueOf(rs.getString("kind")), rs.getTimestamp("started_at").toInstant(),
                    end == null ? null : end.toInstant(), Map.of());
        }, id);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "Call not found");
        Call c = rows.getFirst();
        Map<Long,Boolean> participants = new HashMap<>();
        db.query("SELECT user_id,muted FROM call_sessions WHERE call_id=? AND left_at IS NULL",
                rs -> { participants.put(rs.getLong(1), rs.getBoolean(2)); }, id);
        return new Call(id,c.groupId(),c.hostId(),c.type(),c.startedAt(),c.endedAt(),participants);
    }

    void add(UUID id, long user) {
        db.update("INSERT INTO call_sessions(call_id,user_id) VALUES (?,?)", id,user);
    }

    boolean hasMedia(UUID id, Long user) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM call_sessions WHERE call_id=? AND media_seen IS NOT NULL
            AND left_at IS NULL AND (CAST(? AS bigint) IS NULL OR user_id=?))
            """, Boolean.class,id,user,user));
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
