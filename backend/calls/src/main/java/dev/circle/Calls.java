package dev.circle;
import java.time.*;
import java.util.*;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/activity/{id}/call")
public class Calls {
    private final GroupsClient groups;
    private final JdbcClient db;
    private final RestClient client=RestClient.create("http://livekit:7880/twirp/livekit.RoomService");
    private final CallEvents events;
    Calls(GroupsClient groups, JdbcClient db, CallEvents events) {
        this.groups = groups;
        this.db = db;
        this.events = events;
    }
    record Call(UUID room,boolean video,String host,Instant ends){}
    record Entry(Call call,String token){}
    String token(String uid,String name,Map<String,Object> grant,long ttl)throws Exception{
        var claims=new JWTClaimsSet.Builder().issuer("circledev").subject(uid).claim("name",name)
            .claim("video",grant).expirationTime(Date.from(Instant.now().plusSeconds(ttl))).build();
        var jwt=new SignedJWT(new JWSHeader(JWSAlgorithm.HS256),claims);
        jwt.sign(new MACSigner(System.getenv("LIVEKIT_SECRET")));
        return jwt.serialize();
    }
    void rpc(String action,Map<String,Object> args)throws Exception{
        String auth=token("circle","CircleUp",Map.of("roomCreate",true),60);
        client.post().uri("/"+action).headers(h->h.setBearerAuth(auth)).body(args).retrieve().toBodilessEntity();
    }
    Call current(UUID id){
        return db.sql("select * from calls where gid=? and ends>now()").param(id)
            .query((rs,i)->new Call(rs.getObject("room",UUID.class),rs.getBoolean("video"),rs.getString("host"),rs.getTimestamp("ends").toInstant()))
            .optional().orElse(null);
    }
    @GetMapping("/incoming")
    public List<UUID> incoming(@PathVariable UUID id,@AuthenticationPrincipal Jwt u){
        List<UUID> eligible=groups.eligible(u);
        if(eligible.isEmpty())return List.of();
        return db.sql("select gid from calls where gid in (:ids) and ends>now() and host<>:user")
            .param("ids",eligible).param("user",u.getSubject()).query(UUID.class).list();
    }
    @GetMapping
    public Call status(@PathVariable UUID id,@AuthenticationPrincipal Jwt u){
        return groups.check(id,u).rules().calls()?current(id):null;
    }
    @PostMapping
    @Transactional(rollbackFor=Exception.class)
    public Entry enter(@PathVariable UUID id,@AuthenticationPrincipal Jwt u,@RequestParam boolean video)throws Exception{
        var r=groups.check(id,u).rules();
        if(!r.calls())throw new ResponseStatusException(FORBIDDEN);
        // Serialize competing room creation requests for the same group.
        db.sql("select pg_advisory_xact_lock(hashtext(?))").param(id.toString()).query((rs,i)->true).single();
        Call c=current(id);
        if(c==null){
            UUID room=UUID.randomUUID();
            rpc("CreateRoom",Map.of("name",room.toString(),"max_participants",r.participants(),"empty_timeout",r.minutes()*60));
            db.sql("insert into calls(gid,room,video,host,ends) values(?,?,?,?,?)")
                .params(id,room,video,u.getSubject(),java.sql.Timestamp.from(Instant.now().plusSeconds(r.minutes()*60L))).update();
            events.started(id, room, video, u);
            c=current(id);
        }
        String token=token(u.getSubject(),u.getClaimAsString("preferred_username"),
            Map.of("roomJoin",true,"room",c.room.toString(),"canPublishSources",c.video?List.of("microphone","camera"):List.of("microphone")),
            Math.min(60,Math.max(1,Duration.between(Instant.now(),c.ends).getSeconds())));
        return new Entry(c,token);
    }
    @DeleteMapping
    public void end(@PathVariable UUID id,@AuthenticationPrincipal Jwt u)throws Exception{
        groups.check(id,u);
        Call c=current(id);
        if(c==null||!u.getSubject().equals(c.host))throw new ResponseStatusException(FORBIDDEN);
        close(id,c.room);
    }
    void close(UUID id,UUID room)throws Exception{
        try{rpc("DeleteRoom",Map.of("room",room.toString()));}
        catch(org.springframework.web.client.HttpClientErrorException.NotFound ignored){}
        db.sql("delete from calls where room=?").param(room).update();
        events.ended(id);
    }
    @Scheduled(fixedDelay=1000)
    public void expire()throws Exception{
        var expired=db.sql("select gid,room from calls where ends<=now()").query((rs,i)->List.of(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class))).list();
        for(var pair:expired)close(pair.get(0),pair.get(1));
    }
}
