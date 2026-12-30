package dev.circle;

import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
class ChatStore {
    private final JdbcClient db;
    ChatStore(JdbcClient db) { this.db = db; }

    record Message(long id, UUID room, String sender, String name, String body, OffsetDateTime sentAt,
                   String filename, String mime, Integer bytes, long recipients, long delivered, long seen, boolean encrypted, boolean deleted) {}
    record Deletion(String type, UUID room, long id, boolean everyone, String hash) {}
    record Removal(Deletion event, List<String> recipients) {}
    record Person(String uid, String name) {}
    record Direct(UUID id, String uid, String name) {}
    record FileData(String filename, String mime, byte[] content) {}
    record Dispatch(Message message, List<Person> audience) {}

    String user(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList("roles");
        if (roles == null || (!roles.contains("circle-member") && !roles.contains("circle-admin"))
            || jwt.getExpiresAt() == null || !jwt.getExpiresAt().isAfter(java.time.Instant.now()))
            throw new ResponseStatusException(FORBIDDEN);
        return jwt.getSubject();
    }

    List<Person> audience(UUID room, String uid) {
        var people = db.sql("""
            SELECT p.uid,p.name FROM participants t
            JOIN public.profiles p ON t.uid=p.uid AND NOT p.blocked WHERE t.room=?
            """).param(room).query(Person.class).list();
        if (people.stream().noneMatch(p -> p.uid.equals(uid))) throw new ResponseStatusException(FORBIDDEN);
        return people;
    }

    boolean isDirect(UUID room) {
        return db.sql("SELECT EXISTS(SELECT FROM directs WHERE id=?)").param(room).query(Boolean.class).single();
    }

    List<Direct> directs(String uid) {
        return db.sql("""
            SELECT d.id,p.uid,p.name FROM directs d
            JOIN public.profiles p ON p.uid=CASE WHEN d.a=? THEN d.b ELSE d.a END
            WHERE (d.a=? OR d.b=?) AND NOT p.blocked ORDER BY p.name
            """).params(uid,uid,uid).query(Direct.class).list();
    }

    UUID start(String uid, String peer) {
        if (peer==null || uid.equals(peer)) throw new ResponseStatusException(BAD_REQUEST);
        return db.sql("""
            INSERT INTO directs(a,b)
            SELECT least(x.uid,y.uid), greatest(x.uid,y.uid)
            FROM public.members x JOIN public.members y USING(gid)
            JOIN public.circles c ON c.id=x.gid AND NOT c.disabled
            JOIN public.profiles p ON p.uid=y.uid AND NOT p.blocked
            WHERE x.uid=? AND y.uid=? LIMIT 1
            ON CONFLICT (a,b) DO UPDATE SET a=excluded.a RETURNING id
            """).params(uid,peer).query(UUID.class).optional()
            .orElseThrow(() -> new ResponseStatusException(FORBIDDEN));
    }

    List<Message> history(UUID room, String uid, Long before, Long after, boolean attachments) {
        audience(room,uid);
        return db.sql("""
            SELECT * FROM timeline WHERE room=? AND id<? AND id>?
            AND (NOT ? OR filename IS NOT NULL)
            AND NOT EXISTS (SELECT FROM hidden_messages WHERE uid=? AND message=timeline.id)
            ORDER BY id """ + (after==null ? " DESC" : " ASC") + " LIMIT 50")
            .params(room,before==null ? Long.MAX_VALUE : before,after==null ? 0L : after,attachments,uid)
            .query(Message.class).list().stream().sorted(Comparator.comparingLong(Message::id)).toList();
    }

    FileData file(UUID room, String uid, long id) {
        audience(room,uid);
        return db.sql("""
            SELECT filename,mime,content FROM messages WHERE room=? AND id=? AND content IS NOT NULL
            AND NOT deleted AND NOT EXISTS (SELECT FROM hidden_messages WHERE uid=? AND message=messages.id)
            """).params(room,id,uid).query(FileData.class).optional().orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }

    Message message(long id) {
        return db.sql("SELECT * FROM timeline WHERE id=?").param(id).query(Message.class).single();
    }

    List<Message> sent(UUID room,String uid,UUID request) {
        return db.sql("""
            SELECT * FROM timeline WHERE id=(SELECT id FROM messages
                WHERE room=? AND sender=? AND client_request=?)
            AND NOT EXISTS (SELECT FROM hidden_messages WHERE uid=? AND message=timeline.id)
            """).params(room,uid,request,uid).query(Message.class).list();
    }

    List<Deletion> deletions(String uid) {
        return db.sql("""
            SELECT 'deleted' AS type,m.room,m.id,h.message IS NULL AS everyone,m.history_hash AS hash
            FROM messages m JOIN participants t ON t.room=m.room AND t.uid=?
            LEFT JOIN hidden_messages h ON h.message=m.id AND h.uid=t.uid
            WHERE m.deleted OR h.message IS NOT NULL
            """).param(uid).query(Deletion.class).list();
    }

    @Transactional
    public Removal remove(UUID room, long id, String uid, boolean everyone) {
        var people=audience(room,uid);
        var sender=db.sql("SELECT sender FROM messages WHERE room=? AND id=? FOR UPDATE")
            .params(room,id).query(String.class).optional().orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
        if(everyone && !uid.equals(sender)) throw new ResponseStatusException(FORBIDDEN);
        String hash=db.sql("SELECT history_hash FROM messages WHERE id=?").param(id)
            .query(String.class).optional().orElse(null);
        if(everyone) {
            // Preserve the ID and request deduplication key, never the original payload.
            db.sql("""
                UPDATE messages SET deleted=true,body='This message was deleted',
                    filename=NULL,mime=NULL,content=NULL WHERE id=?
                """).param(id).update();
            db.sql("DELETE FROM receipts WHERE message=?").param(id).update();
            if(hash!=null) db.sql("DELETE FROM history_backups WHERE hash=?").param(hash).update();
        } else {
            db.sql("INSERT INTO hidden_messages(uid,message) VALUES (?,?) ON CONFLICT DO NOTHING")
                .params(uid,id).update();
            if(hash!=null) db.sql("DELETE FROM history_backups WHERE hash=? AND uid=?").params(hash,uid).update();
        }
        return new Removal(new Deletion("deleted",room,id,everyone,hash),
            everyone ? people.stream().map(Person::uid).toList() : List.of(uid));
    }

    @Transactional
    public Dispatch send(UUID room, String uid, String text, FileData file, UUID request) {
        var people = audience(room,uid);
        if(request!=null) {
            var existing=sent(room,uid,request);
            if(!existing.isEmpty()) return new Dispatch(existing.getFirst(),List.of());
        }
        if (db.sql("select exists(select 1 from public.circles where id=? and restricted and owner<>?)")
                .params(room,uid).query(Boolean.class).single())
            throw new ResponseStatusException(FORBIDDEN);
        String roster=String.join(",",people.stream().map(Person::uid).sorted().toList());
        if (text==null || text.length()>131072 || !text.startsWith("cu2:"+roster+":")
                || !text.stripTrailing().endsWith("-----END PGP MESSAGE-----"))
            throw new ResponseStatusException(BAD_REQUEST);
        var parts=text.split(":",4);
        if(parts.length!=4 || !parts[3].startsWith("-----BEGIN PGP MESSAGE-----"))
            throw new ResponseStatusException(BAD_REQUEST);
        List<UUID> ids;
        try { ids=Arrays.stream(parts[2].split(",")).map(UUID::fromString).toList(); }
        catch(IllegalArgumentException ex){throw new ResponseStatusException(BAD_REQUEST);}
        // Consume every reserved device key exactly once, atomically with the message.
        var devices=db.sql("""
            UPDATE prekeys SET spent=true WHERE id IN (:ids) AND room=:room AND claimed_by=:sender
              AND NOT spent AND claimed_at>now()-interval '5 minutes' RETURNING device
            """).param("ids",ids).param("room",room).param("sender",uid).query(UUID.class).list();
        var required=Prekeys.targets(db,people.stream().map(Person::uid).toList(),devices)
            .stream().map(Prekeys.Device::id).toList();
        if(ids.isEmpty() || ids.size()!=devices.size() || devices.size()!=required.size()
            || !new HashSet<>(devices).equals(new HashSet<>(required)))throw new ResponseStatusException(BAD_REQUEST);
        if(!db.sql("SELECT EXISTS(SELECT FROM identities WHERE uid=?)").param(uid).query(Boolean.class).single())
            throw new ResponseStatusException(FORBIDDEN);
        if (people.size()==1 && db.sql("SELECT EXISTS(SELECT FROM directs WHERE id=?)")
            .param(room).query(Boolean.class).single()) throw new ResponseStatusException(FORBIDDEN);
        long id = db.sql("""
            INSERT INTO messages(room,sender,body,filename,mime,content,history_hash,client_request)
            VALUES (:room,:uid,:body,:name,:mime,:data,encode(sha256(convert_to(:body,'UTF8')),'hex'),:request) RETURNING id
            """).param("room",room).param("uid",uid).param("body",text.strip())
            .param("request",request,java.sql.Types.OTHER)
            .param("name",file==null ? null : file.filename, java.sql.Types.VARCHAR)
            .param("mime",file==null ? null : file.mime, java.sql.Types.VARCHAR)
            .param("data",file==null ? null : file.content, java.sql.Types.BINARY)
            .query(Long.class).single();
        for (Person p: people) if (!p.uid.equals(uid))
            db.sql("INSERT INTO receipts(message,recipient) VALUES(?,?)").params(id,p.uid).update();
        return new Dispatch(message(id), people);
    }

    List<Message> pending(String uid,long after) {
        return db.sql("""
            SELECT m.* FROM timeline m JOIN receipts r ON m.id=r.message
            JOIN participants t ON t.room=m.room AND t.uid=r.recipient
            WHERE r.recipient=? AND r.delivered_at IS NULL AND m.id>?
            AND NOT EXISTS (SELECT FROM hidden_messages WHERE uid=r.recipient AND message=m.id)
            ORDER BY m.id LIMIT 100
            """).params(uid,after).query(Message.class).list();
    }

    record Unread(UUID room,long total) {}
    List<Unread> unread(String uid) {
        return db.sql("""
            SELECT m.room,count(*) AS total FROM receipts r JOIN messages m ON r.message=m.id
            JOIN participants t ON t.room=m.room AND t.uid=r.recipient
            WHERE r.recipient=? AND r.read_at IS NULL
            AND NOT EXISTS (SELECT FROM hidden_messages WHERE uid=r.recipient AND message=m.id)
            GROUP BY m.room
            """).param(uid).query(Unread.class).list();
    }

    @Transactional
    public List<Long> acknowledge(UUID room, String uid, List<Long> ids, boolean read) {
        if (ids==null || ids.isEmpty() || ids.size()>100) throw new ResponseStatusException(BAD_REQUEST);
        audience(room,uid);
        return db.sql("""
            UPDATE receipts r SET delivered_at=coalesce(delivered_at,now()),
                read_at=CASE WHEN :read THEN coalesce(read_at,now()) ELSE read_at END
            FROM messages m WHERE r.message=m.id AND m.room=:room AND r.recipient=:uid
                AND NOT EXISTS (SELECT FROM hidden_messages WHERE uid=:uid AND message=m.id)
                AND r.message IN (:ids) AND (delivered_at IS NULL OR (:read AND read_at IS NULL))
            RETURNING r.message
            """).param("read",read).param("room",room).param("uid",uid).param("ids",ids)
            .query(Long.class).list();
    }
}
