package com.circleup.calls;

import java.security.*;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@ConditionalOnProperty(name="circleup.members",havingValue="true")
@RequestMapping("/api/v1/account")
public class Accounts {
    private final JdbcTemplate db;
    private final DemoDirectory directory;
    private final GuestLinks links;
    private final String first;
    private long window;
    private int attempts;
    public Accounts(JdbcTemplate db, DemoDirectory directory, GuestLinks links,
                    @Value("${CIRCLEUP_FIRST:}") String first) {
        this.db=db; this.directory=directory; this.links=links; this.first=first;
    }
    public record Login(String name,String password,boolean create,UUID link,String first){}
    public record Profile(long id,String name){}
    private record Account(long id,byte[] salt,byte[] verifier){}
    private byte[] derive(String password,byte[] salt){
        var spec=new PBEKeySpec(password.toCharArray(),salt,600000,256);
        try{return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();}
        catch(GeneralSecurityException e){throw new IllegalStateException(e);}
        finally{spec.clearPassword();}
    }
    private String cookie(String value,int seconds){
        return ResponseCookie.from("__Host-circle",value).httpOnly(true).secure(true).sameSite("Strict")
                .path("/").maxAge(seconds).build().toString();
    }
    private synchronized void throttle(){
        long now=System.currentTimeMillis();
        if(now-window>60000){window=now;attempts=0;}
        if(++attempts>45)throw new ResponseStatusException(TOO_MANY_REQUESTS,"Try again in one minute.");
    }
    @PostMapping("/signin")
    @Transactional
    public ResponseEntity<Profile> signIn(@RequestBody Login input){
        throttle();
        String name=input.name()==null?"":input.name().strip().toLowerCase(Locale.ROOT);
        if(!name.matches("[a-z0-9_.-]{3,32}")||input.password()==null||input.password().length()<12||input.password().length()>128)
            throw new ResponseStatusException(BAD_REQUEST,"Use a 3–32 character username and a 12–128 character password.");
        UUID invite=input.link()==null?null:links.resolve(input.link());
        long id;
        if(input.create()){
            if(invite==null){
                if(first.length()<32 || !first.equals(input.first()))throw new ResponseStatusException(FORBIDDEN,"An invitation is required.");
                db.execute("LOCK TABLE circle_accounts IN SHARE ROW EXCLUSIVE MODE");
                if(Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM circle_accounts)",Boolean.class)))
                    throw new ResponseStatusException(CONFLICT,"Setup already complete. Sign in from the public app link.");
            }
            byte[] salt=new byte[16]; new SecureRandom().nextBytes(salt);
            id=directory.register(name).id();
            if(db.update("INSERT INTO circle_accounts(member_id,username,salt,verifier) VALUES (?,?,?,?) ON CONFLICT DO NOTHING",
                    id,name,salt,derive(input.password(),salt))==0)
                throw new ResponseStatusException(CONFLICT,"Username taken. Sign in or choose another name.");
        }else{
            var rows=db.query("SELECT member_id,salt,verifier FROM circle_accounts WHERE username=?",
                    (r,i)->new Account(r.getLong(1),r.getBytes(2),r.getBytes(3)),name);
            var account=rows.isEmpty()?new Account(0,new byte[16],new byte[32]):rows.getFirst();
            if(!MessageDigest.isEqual(account.verifier(),derive(input.password(),account.salt()))||account.id()==0)
                throw new ResponseStatusException(UNAUTHORIZED,"Check your username and password.");
            id=account.id();
        }
        if(invite!=null)directory.join(id,invite);
        UUID token=UUID.randomUUID();
        db.update("DELETE FROM circle_sessions WHERE expires_at<=now()");
        db.update("INSERT INTO circle_sessions(token,member_id) VALUES (?,?)",token,id);
        return ResponseEntity.ok().header("Set-Cookie",cookie(token.toString(),604800)).body(new Profile(id,name));
    }
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@CookieValue("__Host-circle") UUID session){
        db.update("DELETE FROM circle_sessions WHERE token=?",session);
        return ResponseEntity.noContent().header("Set-Cookie",cookie("",0)).build();
    }
    @GetMapping("/me")
    public Profile me(@RequestHeader("Authorization") String auth){
        long id=directory.identify(auth);
        return new Profile(id,db.queryForObject("SELECT username FROM circle_accounts WHERE member_id=?",String.class,id));
    }
    @PostMapping("/join")
    public DemoDirectory.Group join(@RequestHeader("Authorization") String auth,@RequestBody Map<String,UUID> input){
        return directory.join(directory.identify(auth),links.resolve(input.get("link")));
    }
    @GetMapping("/incoming")
    public List<Map<String,Object>> incoming(@RequestHeader("Authorization") String auth){
        long user=directory.identify(auth);
        return db.queryForList("""
            SELECT c.id,g.id AS gid,g.title,a.username AS caller,c.kind,c.recipient_id AS recipient FROM call_rooms c
            JOIN demo_groups g ON c.group_id=g.id JOIN demo_members m ON g.id=m.group_id
            JOIN circle_accounts a ON a.member_id=c.host_id
            WHERE m.guest_id=? AND c.ended_at IS NULL AND c.host_id<>?
            AND ((c.recipient_id=? AND c.answered_at IS NULL AND c.started_at>now()-interval '45 seconds')
              OR (c.recipient_id IS NULL AND NOT EXISTS(SELECT 1 FROM call_sessions s WHERE s.user_id=? AND (s.left_at IS NULL OR s.call_id=c.id))))
            ORDER BY c.started_at DESC
            """,user,user,user,user);
    }
}
