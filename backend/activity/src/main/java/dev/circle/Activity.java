package dev.circle;


import java.time.*;
import java.util.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/activity/{id}")
public class Activity {
    private final JdbcClient db;
    private final StringRedisTemplate redis;
    private final RestClient groups = RestClient.create("http://groups:8082/api/groups");

    Activity(JdbcClient db, StringRedisTemplate redis) {
        this.db = db;
        this.redis = redis;
    }

    record Member(String uid, String name) {}
    record Group(List<Member> members,Rules rules) {}
    record Rules(boolean expenses, boolean events, boolean pins,int minimum,boolean photos,boolean calls,int imageMb,int storageMb,int participants,int minutes) {}
    record Input(String kind, String body, String detail,String mode,Map<String,String> parts) {}
    record Post(long id, String author, String name, String kind, String body, String detail, Instant created) {}
    record Vote(long post, String uid, String answer) {}
    record Feed(List<Post> posts, List<Vote> votes, List<String> online) {}

    Group check(UUID id, Jwt user) {
        // Forward the same signed token. Groups decides who belongs here.
        Group result=groups.get().uri("/"+id).headers(h -> h.setBearerAuth(user.getTokenValue()))
            .retrieve().onStatus(status -> status.is4xxClientError(), (req,res) -> {
                throw new ResponseStatusException(FORBIDDEN);
            }).body(Group.class);
        if(result==null||result.members.size()<result.rules.minimum)throw new ResponseStatusException(FORBIDDEN);
        return result;
    }

    @GetMapping
    public Feed feed(@PathVariable UUID id, @AuthenticationPrincipal Jwt user) {
        Group group = check(id,user);
        String prefix = "online:"+id+":";
        redis.opsForValue().set(prefix+user.getSubject(),"1",Duration.ofSeconds(15));
        List<String> keys = group.members.stream().map(m -> prefix+m.uid).toList();
        List<String> active = redis.opsForValue().multiGet(keys);
        List<String> online = new ArrayList<>();
        for (int i=0; i<keys.size(); i++) {
            if (active.get(i)!=null) online.add(group.members.get(i).uid);
        }
        List<Post> posts = db.sql("select id,author,name,kind,body,detail,created from posts where gid=? order by id desc limit 100")
            .param(id).query((rs,i) -> new Post(rs.getLong(1),rs.getString(2),rs.getString(3),
                rs.getString(4),rs.getString(5),rs.getString(6),rs.getTimestamp(7).toInstant())).list();
        List<Vote> votes = db.sql("select post,uid,answer from votes where post in (select id from posts where gid=? order by id desc limit 100)")
            .param(id).query(Vote.class).list();
        return new Feed(posts.reversed(),votes,online);
    }

    @PostMapping
    @org.springframework.transaction.annotation.Transactional
    public void send(@PathVariable UUID id,@AuthenticationPrincipal Jwt user,@RequestBody Input input) {
        Group group = check(id,user);
        Rules r = group.rules;
        if (input.body == null || input.body.isBlank() || input.body.length()>2000 ||
            input.kind == null || input.detail == null || input.detail.length()>100)
            throw new ResponseStatusException(BAD_REQUEST);
        String detail = "";
        try {
            switch(input.kind) {
                case "text" -> {}
                case "expense" -> {
                    if (!r.expenses) throw new ResponseStatusException(FORBIDDEN);
                    Ledger.lock(db,id);
                    detail=Ledger.record(db,id,input,group.members,user.getSubject());
                }
                case "event" -> {
                    if (!r.events) throw new ResponseStatusException(FORBIDDEN);
                    detail = Instant.parse(input.detail).toString();
                }
                case "pin" -> {
                    if (!r.pins) throw new ResponseStatusException(FORBIDDEN);
                    String[] coords = input.detail.split(",");
                    if (coords.length!=2 || !(Math.abs(Double.parseDouble(coords[0]))<=90)
                        || !(Math.abs(Double.parseDouble(coords[1]))<=180)) throw new IllegalArgumentException();
                    detail = input.detail;
                }
                default -> throw new IllegalArgumentException();
            }
        } catch (ArithmeticException | IllegalArgumentException | DateTimeException ex) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        long post=post(id,user,input.kind,input.body,detail);
        if(input.kind.equals("event")&&Instant.parse(detail).isAfter(Instant.now()))
            db.sql("insert into reminders values(?,?,?)").params(post,id,java.sql.Timestamp.from(Instant.parse(detail).minusSeconds(900))).update();
    }
    long post(UUID id,Jwt user,String kind,String body,String detail){
        long key=db.sql("insert into posts(gid,author,name,kind,body,detail) values (?,?,?,?,?,?) returning id")
            .params(id,user.getSubject(),user.getClaimAsString("preferred_username"),kind,body,detail).query(Long.class).single();
        signal(id,kind);
        return key;
    }
    void signal(UUID id,String kind){
        db.sql("insert into outbox(gid,kind) values (?,?)").params(id,kind).update();
    }

    @PutMapping("/{post}/{answer}")
    public void vote(@PathVariable UUID id,@PathVariable long post,@PathVariable String answer,
                     @AuthenticationPrincipal Jwt user) {
        if (!check(id,user).rules.events || !List.of("Yes","No","Maybe").contains(answer))
            throw new ResponseStatusException(FORBIDDEN);
        int changed = db.sql("""
            insert into votes select id,?,? from posts where gid=? and id=? and kind='event'
            on conflict(post,uid) do update set answer=excluded.answer
            """).params(user.getSubject(),answer,id,post).update();
        if (changed==0) throw new ResponseStatusException(NOT_FOUND);
        signal(id,"vote");
    }
}
