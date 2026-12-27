package dev.circle;
import java.time.*;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/groups")
public class Policy {
    private final JdbcClient db;
    private final ObjectMapper mapper;
    Policy(JdbcClient db,ObjectMapper mapper){this.db=db;this.mapper=mapper;}

    record Rules(int capacity,boolean expenses,boolean events,boolean pins,
        int minimum,int registerMin,int registerMax,int joinMin,int joinMax,
        boolean photos,boolean calls,int imageMb,int storageMb,int participants,int minutes){}
    record Profile(String uid,String name,LocalDate dob,String scope,boolean blocked,String phone){}
    record Registration(LocalDate dob){}
    record Change(String scope,boolean blocked,String phone){}
    record Reason(String reason){}

    void admin(Jwt user){
        profile(user);
        List<String> roles=user.getClaimAsStringList("roles");
        if(roles==null||!roles.contains("circle-admin")) throw new ResponseStatusException(FORBIDDEN);
    }
    static void require(boolean ok){if(!ok) throw new ResponseStatusException(BAD_REQUEST);}
    static void allowed(boolean ok){if(!ok) throw new ResponseStatusException(FORBIDDEN);}

    Rules read(String scope){
        var json=db.sql("select settings from policies where scope=? or scope='global' order by (scope=?) desc limit 1")
            .params(scope,scope).query(String.class).optional();
        if(json.isEmpty()) return db.sql("select * from rules where id=1").query((rs,i)->new Rules(
            rs.getInt("capacity"),rs.getBoolean("expenses"),rs.getBoolean("events"),rs.getBoolean("pins"),
            1,13,120,13,120,true,true,10,200,8,60)).single();
        try{return mapper.readValue(json.get(),Rules.class);}catch(Exception e){throw new IllegalStateException(e);}
    }
    @GetMapping("/rules")
    public Rules rules(@AuthenticationPrincipal Jwt u,@RequestParam(required=false) String scope){
        if(scope!=null){admin(u);return read(scope);}
        return read(profile(u).scope);
    }
    @PutMapping("/rules")
    public Rules update(@AuthenticationPrincipal Jwt u,@RequestParam(defaultValue="global") String scope,@RequestBody Rules r)throws Exception{
        admin(u);
        require(scope.matches("[a-zA-Z0-9_-]{1,40}")&&r.minimum>=1&&r.minimum<=r.capacity&&r.capacity>=2&&r.capacity<=500
            &&r.registerMin>=0&&r.registerMax<=120&&r.registerMin<=r.registerMax&&r.joinMin>=0&&r.joinMax<=120&&r.joinMin<=r.joinMax
            &&r.imageMb>=1&&r.imageMb<=20&&r.storageMb>=r.imageMb&&r.storageMb<=100000
            &&r.participants>=2&&r.participants<=100&&r.minutes>=1&&r.minutes<=480);
        db.sql("insert into policies values (?,?) on conflict(scope) do update set settings=excluded.settings")
            .params(scope,mapper.writeValueAsString(r)).update();
        return r;
    }
    // APISIX calls this before forwarding a private REST request.
    // Spring Security has already verified the Keycloak token.
    @GetMapping("/authorize")
    public void authorize(@AuthenticationPrincipal Jwt u){
        var roles = u.getClaimAsStringList("roles");
        allowed(roles != null && (roles.contains("circle-member") || roles.contains("circle-admin")));
        allowed(u.getExpiresAt()!=null && u.getExpiresAt().isAfter(Instant.now()));
        allowed(!db.sql("select blocked from profiles where uid=?")
            .param(u.getSubject()).query(Boolean.class).optional().orElse(false));
    }

    record DisplayName(String name) {}

    @PutMapping("/profile")
    @org.springframework.transaction.annotation.Transactional
    public Profile rename(@AuthenticationPrincipal Jwt u, @RequestBody DisplayName input){
        profile(u);
        require(input.name != null && !input.name.isBlank() && input.name.length() <= 60);
        String name = input.name.strip();
        db.sql("update profiles set name=? where uid=?").params(name,u.getSubject()).update();
        db.sql("update members set name=? where uid=?").params(name,u.getSubject()).update();
        return profile(u);
    }

    @GetMapping("/profile")
    public Profile profile(@AuthenticationPrincipal Jwt u){
        authorize(u);
        String name=u.getClaimAsString("preferred_username");
        // Only the three original verified local fixtures have a sample birthday.
        if(Boolean.TRUE.equals(u.getClaimAsBoolean("email_verified")) && Set.of("asha","ravi","manager").contains(name)&& (name+"@example.test").equals(u.getClaimAsString("email")))
            save(u,LocalDate.of(2000,1,1));
        Profile p=db.sql("select uid,name,dob,scope,blocked,phone from profiles where uid=?")
            .param(u.getSubject()).query(Profile.class).optional().orElseThrow(()->new ResponseStatusException(PRECONDITION_REQUIRED));
        allowed(!p.blocked);
        return p;
    }
    private void save(Jwt u,LocalDate dob){
        String email=Boolean.TRUE.equals(u.getClaimAsBoolean("email_verified"))?u.getClaimAsString("email"):"";
        db.sql("insert into profiles(uid,name,dob,email) values (?,?,?,?) on conflict do nothing")
            .params(u.getSubject(),u.getClaimAsString("preferred_username"),dob,email==null?"":email).update();
    }
    static int age(LocalDate dob){return Period.between(dob,LocalDate.now(ZoneOffset.UTC)).getYears();}
    @PostMapping("/profile")
    public Profile register(@AuthenticationPrincipal Jwt u,@RequestBody Registration input){
        authorize(u);
        Rules r=read("global");
        require(input.dob!=null&&!input.dob.isAfter(LocalDate.now())&&age(input.dob)>=r.registerMin&&age(input.dob)<=r.registerMax);
        save(u,input.dob);
        return profile(u);
    }
    @GetMapping("/manage")
    public Object dashboard(@AuthenticationPrincipal Jwt u){
        admin(u);
        return Map.of("scopes",db.sql("select scope from policies order by scope").query(String.class).list(),
            "people",db.sql("select uid,name,scope,blocked,phone from profiles order by name").query().listOfRows(),
            "groups",db.sql("select id,name,scope,disabled from circles order by name").query().listOfRows(),
            "reports",db.sql("select reports.id,coalesce(circles.name,'Deleted group') as name,reason,resolved from reports left join circles on gid=circles.id order by reports.id desc").query().listOfRows());
    }
    @PutMapping("/manage/users/{uid}")
    public void user(@AuthenticationPrincipal Jwt u,@PathVariable String uid,@RequestBody Change c){
        admin(u);require(c.scope!=null&&c.scope.matches("[a-zA-Z0-9_-]{1,40}")&&(!c.blocked||!uid.equals(u.getSubject())));
        String phone=c.phone==null?"":c.phone;
        require(phone.isEmpty()||phone.matches("[+][0-9]{7,15}"));
        db.sql("update profiles set scope=?,blocked=?,phone=? where uid=?").params(c.scope,c.blocked,phone,uid).update();
    }
    @PutMapping("/manage/groups/{id}")
    public void group(@AuthenticationPrincipal Jwt u,@PathVariable UUID id,@RequestBody Change c){
        admin(u);require(c.scope!=null&&c.scope.matches("[a-zA-Z0-9_-]{1,40}"));
        db.sql("update circles set scope=?,disabled=? where id=?").params(c.scope,c.blocked,id).update();
    }
    @PutMapping("/manage/reports/{id}")
    public void resolve(@AuthenticationPrincipal Jwt u,@PathVariable long id){
        admin(u);db.sql("update reports set resolved=true where id=?").param(id).update();
    }
    @PostMapping("/{id}/report")
    public void report(@AuthenticationPrincipal Jwt u,@PathVariable UUID id,@RequestBody Reason r){
        profile(u);require(r.reason!=null&&!r.reason.isBlank()&&r.reason.length()<=500);
        allowed(db.sql("insert into reports(gid,author,reason) select gid,uid,? from members where uid=? and gid=?")
            .params(r.reason,u.getSubject(),id).update()==1);
    }
}
