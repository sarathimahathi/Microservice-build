package dev.circle;

import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/chat")
public class Prekeys {
    private final ChatStore store;
    private final JdbcClient db;
    record Upload(UUID id, String publicKey, String signature, long expires) {}
    record Device(UUID id,String uid) {}
    // A live browser checks in every minute. Give it two checks to replenish.
    // A claimed last key must still count when the corresponding send commits.
    static List<Device> targets(JdbcClient db, List<String> people, List<UUID> reserved) {
        var query=db.sql("""
            SELECT d.id,d.uid FROM devices d
            WHERE d.uid IN (:people) AND d.active_at>now()-interval '7 days'
              AND (d.active_at>now()-interval '2 minutes'
                OR EXISTS (SELECT 1 FROM prekeys k WHERE k.device=d.id
                     AND k.claimed_at IS NULL AND k.expires>extract(epoch from now())+3600)
            """ + (reserved.isEmpty() ? "" : " OR d.id IN (:reserved)") + ") ORDER BY d.uid,d.id")
            .param("people", people);
        if (!reserved.isEmpty()) query.param("reserved",reserved);
        var targets=query.query(Device.class).list();
        if (targets.stream().map(Device::uid).distinct().count()!=people.size())
            throw new ResponseStatusException(PRECONDITION_REQUIRED);
        return targets;
    }
    record Key(UUID id, UUID device, String uid, String publicKey, String signature, long expires) {}
    public Prekeys(ChatStore store, JdbcClient db) { this.store=store; this.db=db; }

    @GetMapping("/devices/{device}")
    public int available(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID device) {
        return db.sql("""
          SELECT count(*) FROM prekeys k JOIN devices d ON k.device=d.id
          WHERE d.id=? AND d.uid=? AND k.claimed_at IS NULL
            AND k.expires>extract(epoch from now())+3600
          """).params(device,store.user(jwt)).query(Integer.class).single();
    }

    @PostMapping("/devices/{device}")
    @Transactional
    public void publish(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID device,@RequestBody List<Upload> keys) {
        String uid=store.user(jwt);
        if(keys.size()>40)throw new ResponseStatusException(BAD_REQUEST);
        int changed=db.sql("""
          INSERT INTO devices(id,uid) VALUES(?,?)
          ON CONFLICT(id) DO UPDATE SET active_at=now() WHERE devices.uid=excluded.uid
          """).params(device,uid).update();
        if(changed!=1)throw new ResponseStatusException(FORBIDDEN);
        if(available(jwt,device)+keys.size()>80)throw new ResponseStatusException(TOO_MANY_REQUESTS);
        long now=Instant.now().getEpochSecond();
        for(Upload k:keys){
            if(k==null || k.id==null || k.expires<now+3600 || k.expires>now+8*86400 ||
                k.publicKey==null || k.publicKey.length()>5000 || !k.publicKey.startsWith("-----BEGIN PGP PUBLIC KEY BLOCK-----") ||
                k.signature==null || k.signature.length()>2000)
                throw new ResponseStatusException(BAD_REQUEST);
            db.sql("INSERT INTO prekeys(id,device,public_key,signature,expires) VALUES(?,?,?,?,?)")
                .params(k.id,device,k.publicKey,k.signature,k.expires).update();
        }
        db.sql("DELETE FROM prekeys WHERE device=? AND expires<extract(epoch from now())-3600").param(device).update();
    }

    @PostMapping("/{room}/claim")
    @Transactional
    public List<Key> claim(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID room) {
        return claimFor(store.user(jwt),room);
    }

    @Transactional
    public List<Key> claimFor(String uid,UUID room) {
        List<Key> result=new ArrayList<>();
        var people=store.audience(room,uid).stream().map(ChatStore.Person::uid).sorted().toList();
        for(Device d:targets(db,people,List.of())){
                var person=d.uid();
                var key=db.sql("""
                    UPDATE prekeys SET claimed_by=?,room=?,claimed_at=now()
                    WHERE id=(SELECT id FROM prekeys WHERE device=? AND claimed_at IS NULL
                      AND expires>extract(epoch from now())+3600 ORDER BY expires,id
                      LIMIT 1 FOR UPDATE SKIP LOCKED)
                    RETURNING id,device,? AS uid,public_key,signature,expires
                    """).params(uid,room,d.id,person).query(Key.class).optional()
                    .orElseThrow(()->new ResponseStatusException(PRECONDITION_REQUIRED));
                result.add(key);
        }
        return result;
    }
}
