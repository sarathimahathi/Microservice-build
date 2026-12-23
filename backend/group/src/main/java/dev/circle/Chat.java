package dev.circle;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/groups/{id}/messages")
public class Chat {
    private final Groups groups;
    private final JdbcClient db;

    Chat(Groups groups, JdbcClient db) {
        this.groups = groups;
        this.db = db;
    }

    record Text(String body) {}
    record Message(long id, String sender, String name, String body, OffsetDateTime sentAt) {}

    @GetMapping
    public List<Message> history(@PathVariable UUID id, @AuthenticationPrincipal Jwt user,
                                 @RequestParam(required=false) Long before) {
        groups.group(user,id);
        return db.sql("""
            select * from (
                select m.id,m.sender,p.name,m.body,m.sent_at
                from group_messages m join profiles p on p.uid=m.sender
                where m.gid=? and m.id<? order by m.id desc limit 50
            ) recent order by id
            """).params(id,before == null ? Long.MAX_VALUE : before).query(Message.class).list();
    }

    @PostMapping
    public Message send(@PathVariable UUID id, @AuthenticationPrincipal Jwt user, @RequestBody Text input) {
        groups.group(user,id);
        Policy.require(input.body!=null && !input.body.isBlank() && input.body.length()<=2000);
        // Only the signed-in member can be the sender.
        return db.sql("""
            insert into group_messages(gid,sender,body)
            select gid,uid,? from members where gid=? and uid=?
            returning id,sender,(select name from profiles where uid=sender) as name,body,sent_at
            """).params(input.body.strip(),id,user.getSubject()).query(Message.class).single();
    }
}
