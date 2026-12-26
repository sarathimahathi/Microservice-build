package dev.circle;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/chat")
class Identities {
    private final ChatStore store;
    private final JdbcClient db;
    record Identity(String publicKey,String protectedKey) {}
    record Contact(String uid,String name,String publicKey) {}
    Identities(ChatStore store,JdbcClient db) { this.store=store; this.db=db; }

    @GetMapping("/identity")
    Identity mine(@AuthenticationPrincipal Jwt jwt) {
        return db.sql("SELECT public_key,protected_key FROM identities WHERE uid=?")
            .param(store.user(jwt)).query(Identity.class).optional().orElse(new Identity(null,null));
    }

    @PostMapping("/identity")
    void register(@AuthenticationPrincipal Jwt jwt,@RequestBody Identity keys) {
        if(keys.publicKey==null || keys.protectedKey==null || keys.publicKey.length()>8192 ||
            keys.protectedKey.length()>16384 || !keys.publicKey.startsWith("-----BEGIN PGP PUBLIC KEY BLOCK-----") ||
            !keys.protectedKey.startsWith("-----BEGIN PGP PRIVATE KEY BLOCK-----"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        int n=db.sql("INSERT INTO identities VALUES(?,?,?) ON CONFLICT DO NOTHING")
            .params(store.user(jwt),keys.publicKey,keys.protectedKey).update();
        if(n==0)throw new ResponseStatusException(HttpStatus.CONFLICT);
    }

    @GetMapping("/{room}/keys")
    List<Contact> keys(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID room) {
        return keysFor(store.user(jwt),room);
    }

    List<Contact> keysFor(String uid,UUID room) {
        store.audience(room,uid);
        return db.sql("""
            SELECT p.uid,p.name,i.public_key FROM participants t JOIN public.profiles p ON t.uid=p.uid
            LEFT JOIN identities i ON i.uid=p.uid WHERE t.room=? AND NOT p.blocked ORDER BY p.uid
            """).param(room).query(Contact.class).list();
    }

    @GetMapping("/{room}/author/{uid}")
    Map<String,String> author(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID room,@PathVariable String uid) {
        store.audience(room,store.user(jwt));
        String key=db.sql("""
            SELECT public_key FROM identities WHERE uid=? AND EXISTS
            (SELECT FROM messages WHERE room=? AND sender=identities.uid)
            """).params(uid,room).query(String.class).optional()
            .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
        return Map.of("publicKey",key);
    }
}
