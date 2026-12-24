package dev.circle;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

// Keycloak authenticates the account. Only the client evaluates the passkey PRF.
@RestController
@RequestMapping("/api/chat/restore-passkeys")
class RestorePasskeys {
    private final ChatStore store;
    private final JdbcClient db;

    RestorePasskeys(ChatStore store, JdbcClient db) {
        this.store = store;
        this.db = db;
    }

    record Entry(String credential, String envelope, String signature) {}

    @GetMapping
    List<Entry> list(@AuthenticationPrincipal Jwt jwt) {
        return db.sql("SELECT credential,envelope,signature FROM restore_passkeys WHERE uid=?")
            .param(store.user(jwt)).query(Entry.class).list();
    }

    @PostMapping
    @Transactional
    public void add(@AuthenticationPrincipal Jwt jwt, @RequestBody Entry entry) {
        String uid = store.user(jwt);
        if (entry.credential()==null || !entry.credential().matches("[A-Za-z0-9_-]{1,1364}") ||
            entry.envelope()==null || !entry.envelope().matches("[A-Za-z0-9+/=]{40,8192}") ||
            entry.signature()==null || entry.signature().length()>4096 ||
            !entry.signature().startsWith("-----BEGIN PGP SIGNATURE-----"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        // Serialize quota checks. An account session cannot replace a previously linked key.
        db.sql("SELECT uid FROM identities WHERE uid=? FOR UPDATE").param(uid)
            .query(String.class).optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        if (db.sql("SELECT count(*) FROM restore_passkeys WHERE uid=?").param(uid)
                .query(Integer.class).single() >= 10)
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        db.sql("INSERT INTO restore_passkeys(uid,credential,envelope,signature) VALUES(?,?,?,?) ON CONFLICT DO NOTHING")
            .params(uid,entry.credential(),entry.envelope(),entry.signature()).update();
    }
}
