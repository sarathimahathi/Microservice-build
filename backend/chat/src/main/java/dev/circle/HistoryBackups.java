package dev.circle;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/chat/backups")
class HistoryBackups {
    private final ChatStore store;
    private final JdbcClient db;
    HistoryBackups(ChatStore store, JdbcClient db) { this.store=store; this.db=db; }

    record Entry(String hash, String envelope) {}

    @PostMapping
    @org.springframework.transaction.annotation.Transactional
    public void save(@AuthenticationPrincipal Jwt jwt, @RequestBody Entry entry) {
        String uid=store.user(jwt);
        if (entry.hash()==null || !entry.hash().matches("[0-9a-f]{64}") ||
            entry.envelope()==null || !entry.envelope().matches("[A-Za-z0-9+/=]{40,1024}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        // Serialize with deletion, including a device retrying an old upload.
        if(db.sql("SELECT id FROM messages WHERE history_hash=? AND NOT deleted FOR SHARE")
            .param(entry.hash()).query(Long.class).optional().isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        int n=db.sql("""
            INSERT INTO history_backups(uid,hash,envelope)
            SELECT :uid,m.history_hash,:envelope FROM messages m
            WHERE m.history_hash=:hash AND (m.sender=:uid OR EXISTS
              (SELECT FROM receipts WHERE message=m.id AND recipient=:uid))
            AND EXISTS (SELECT FROM participants WHERE room=m.room AND uid=:uid)
            AND NOT EXISTS (SELECT FROM hidden_messages WHERE message=m.id AND uid=:uid)
            ON CONFLICT DO NOTHING
            """).param("uid",uid).param("hash",entry.hash()).param("envelope",entry.envelope()).update();
        if(n==0 && !db.sql("SELECT EXISTS(SELECT FROM history_backups WHERE uid=? AND hash=?)")
                .params(uid,entry.hash()).query(Boolean.class).single())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    @GetMapping("/{hash:[a-f0-9]{64}}")
    Map<String,String> restore(@AuthenticationPrincipal Jwt jwt, @PathVariable String hash) {
        return db.sql("""
            SELECT b.envelope FROM history_backups b JOIN messages m ON m.history_hash=b.hash
            JOIN participants t ON t.room=m.room AND t.uid=b.uid
            WHERE b.uid=? AND b.hash=? AND NOT m.deleted
              AND NOT EXISTS (SELECT FROM hidden_messages WHERE message=m.id AND uid=b.uid)
            """).params(store.user(jwt),hash).query(String.class).optional()
            .map(value -> Map.of("envelope",value)).orElse(Map.of());
    }
}
