package dev.circle;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/groups")
public class Groups {
    private final JdbcClient db;
    private final Policy policy;
    Groups(JdbcClient db,Policy policy) { this.db = db;this.policy=policy; }
    record Member(String uid, String name, UUID membership) {}
    record Group(UUID id,String name,String owner,UUID invite,List<Member> members,Policy.Rules rules){}
    record NewGroup(String name) {}
    record Contact(String contact) {}

    @GetMapping("/inbox")
    public Object inbox(@AuthenticationPrincipal Jwt u){
        policy.profile(u);
        return db.sql("select invitations.id,name from invitations join circles on gid=circles.id where recipient=? and not disabled")
            .param(u.getSubject()).query().listOfRows();
    }
    @PutMapping("/{id}")
    @Transactional
    public Group rename(@AuthenticationPrincipal Jwt u, @PathVariable UUID id, @RequestBody NewGroup input){
        policy.profile(u);
        Policy.require(input.name!=null && !input.name.isBlank() && input.name.length()<=60);
        Policy.allowed(db.sql("update circles set name=? where id=? and owner=? and not disabled")
            .params(input.name.strip(),id,u.getSubject()).update()==1);
        return group(u,id);
    }

    @PostMapping("/{id}/invite")
    public void invite(@AuthenticationPrincipal Jwt u,@PathVariable UUID id,@RequestBody Contact input){
        Group g=group(u,id); Policy.allowed(g.owner.equals(u.getSubject()));
        Policy.require(input.contact!=null&&!input.contact.isBlank()&&g.members.size()<g.rules.capacity());
        String contact=input.contact.strip();
        db.sql("""
            insert into invitations select gen_random_uuid(),?,uid from profiles
            where not blocked and (lower(email)=lower(?) or phone=?) and uid not in(select uid from members where gid=?)
            on conflict do nothing
            """).params(id,contact,contact,id).update();
    }
    @PostMapping("/inbox/{ticket}/{answer}")
    @Transactional
    public void respond(@AuthenticationPrincipal Jwt u,@PathVariable UUID ticket,@PathVariable boolean answer){
        policy.profile(u);
        UUID gid=db.sql("delete from invitations where id=? and recipient=? returning gid")
            .params(ticket,u.getSubject()).query(UUID.class).optional().orElseThrow(()->new ResponseStatusException(NOT_FOUND));
        db.sql("insert into outbox(kind,gid,uid) values (?,?,?)")
            .params(answer ? "InvitationAccepted" : "InvitationDeclined",gid,u.getSubject()).update();
        if(answer)join(u,db.sql("select invite from circles where id=?").param(gid).query(UUID.class).single());
    }

    @GetMapping
    public List<Group> list(@AuthenticationPrincipal Jwt user) {
        policy.profile(user);
        return db.sql("select gid from members join circles on gid=circles.id where uid=? and not disabled and not archived order by gid").param(user.getSubject())
            .query(UUID.class).list().stream().map(id -> group(user,id)).toList();
    }

    @GetMapping("/archived")
    public Object archived(@AuthenticationPrincipal Jwt u) {
        policy.profile(u);
        return db.sql("""
            select c.id,c.name from members m join circles c on m.gid=c.id
            where m.uid=? and m.archived and not c.disabled order by c.name
            """).param(u.getSubject()).query().listOfRows();
    }

    @PutMapping("/{id}/archive/{archived}")
    public void archive(@AuthenticationPrincipal Jwt u, @PathVariable UUID id, @PathVariable boolean archived) {
        group(u,id);
        db.sql("update members set archived=? where gid=? and uid=?")
            .params(archived,id,u.getSubject()).update();
    }

    @GetMapping("/{id}")
    public Group group(@AuthenticationPrincipal Jwt user, @PathVariable UUID id) {
        policy.profile(user);
        List<Member> members = db.sql("select uid,name,membership from members where gid=? order by uid")
            .param(id).query(Member.class).list();
        if (members.stream().noneMatch(m -> m.uid.equals(user.getSubject())))
            throw new ResponseStatusException(FORBIDDEN);
        return db.sql("select * from circles where id=?").param(id).query((rs,i) -> {
            String owner = rs.getString("owner");
            UUID invite = owner.equals(user.getSubject()) ? rs.getObject("invite",UUID.class) : null;
            Policy.allowed(!rs.getBoolean("disabled"));
            return new Group(id,rs.getString("name"),owner,invite,members,policy.read(rs.getString("scope")));
        }).single();
    }

    @PostMapping
    @Transactional
    public Group create(@AuthenticationPrincipal Jwt user, @RequestBody NewGroup input) {
        if (input.name == null || input.name.isBlank() || input.name.length()>60)
            throw new ResponseStatusException(BAD_REQUEST);
        UUID invite = UUID.randomUUID();
        db.sql("insert into circles(id,name,owner,invite,scope) values (?,?,?,?,?)")
            .params(UUID.randomUUID(),input.name.strip(),user.getSubject(),invite,policy.profile(user).scope()).update();
        return join(user,invite);
    }

    @PostMapping("/join/{code}")
    @Transactional
    public Group join(@AuthenticationPrincipal Jwt user, @PathVariable UUID code) {
        // Lock this group so two people can't both take the last seat.
        UUID id = db.sql("select id from circles where invite=? for update").param(code)
            .query(UUID.class).optional().orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
        List<String> ids = db.sql("select uid from members where gid=?").param(id).query(String.class).list();
        if (!ids.contains(user.getSubject())) {
            Policy.Profile p=policy.profile(user);
            var r=policy.read(db.sql("select scope from circles where id=?").param(id).query(String.class).single());
            int age=Policy.age(p.dob());
            Policy.allowed(age>=r.joinMin()&&age<=r.joinMax());
            if (ids.size() >= r.capacity()) throw new ResponseStatusException(CONFLICT);
            db.sql("insert into members(gid,uid,name) values (?,?,?)")
                .params(id,user.getSubject(),p.name()).update();
        }
        db.sql("update members set archived=false where gid=? and uid=? and archived")
            .params(id,user.getSubject()).update();
        return group(user,id);
    }

    @DeleteMapping("/{id}/members/{uid}")
    @Transactional
    public void remove(@AuthenticationPrincipal Jwt user,@PathVariable UUID id,@PathVariable String uid) {
        group(user,id);
        String owner = db.sql("select owner from circles where id=? for update")
            .param(id).query(String.class).single();
        if (owner.equals(uid) || !(owner.equals(user.getSubject()) || user.getSubject().equals(uid)))
            throw new ResponseStatusException(FORBIDDEN);
        db.sql("delete from members where gid=? and uid=?").params(id,uid).update();
        db.sql("update circles set invite=? where id=?").params(UUID.randomUUID(),id).update();
    }

    @PutMapping("/{id}/owner/{uid}")
    public void transfer(@AuthenticationPrincipal Jwt user,@PathVariable UUID id,@PathVariable String uid) {
        group(user,id);
        int changed = db.sql("update circles set owner=?,invite=? where id=? and owner=? and exists (select 1 from members where gid=? and uid=?)")
            .params(uid,UUID.randomUUID(),id,user.getSubject(),id,uid).update();
        if (changed == 0) throw new ResponseStatusException(FORBIDDEN);
    }
}
