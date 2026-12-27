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
    record Member(String uid, String name, UUID membership, String tag) {}
    record Group(UUID id,String name,String owner,UUID invite,List<Member> members,Policy.Rules rules,String icon,boolean restricted){}
    record NewGroup(String name) {}
    record CreateGroup(String name, Set<String> invitees, Set<String> contacts) {}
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

    record Picture(String icon) {}
    record Restriction(boolean restricted) {}
    record Tag(String tag) {}

    @PutMapping("/{id}/icon")
    public void picture(@AuthenticationPrincipal Jwt u,@PathVariable UUID id,@RequestBody Picture input) {
        policy.profile(u);
        String icon=input.icon;
        if(icon!=null) {
            Policy.require(icon.length()<=90000 && icon.startsWith("data:image/jpeg;base64,"));
            try (var stream=javax.imageio.ImageIO.createImageInputStream(
                    new java.io.ByteArrayInputStream(Base64.getDecoder().decode(icon.substring(23))))) {
                var reader=javax.imageio.ImageIO.getImageReadersByFormatName("JPEG").next();
                try {
                    reader.setInput(stream);
                    Policy.require(reader.getWidth(0)<=512 && reader.getHeight(0)<=512);
                    var output=new java.io.ByteArrayOutputStream();
                    javax.imageio.ImageIO.write(reader.read(0),"JPEG",output);
                    icon="data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(output.toByteArray());
                    Policy.require(icon.length()<=90000);
                } finally { reader.dispose(); }
            } catch (IllegalArgumentException | java.io.IOException e) {
                throw new ResponseStatusException(BAD_REQUEST);
            }
        }
        Policy.allowed(db.sql("update circles set icon=? where id=? and owner=? and not disabled")
            .params(icon,id,u.getSubject()).update()==1);
    }

    @PutMapping("/{id}/restriction")
    public void restrict(@AuthenticationPrincipal Jwt u,@PathVariable UUID id,@RequestBody Restriction input) {
        policy.profile(u);
        Policy.allowed(db.sql("update circles set restricted=? where id=? and owner=? and not disabled")
            .params(input.restricted,id,u.getSubject()).update()==1);
    }

    @PutMapping("/{id}/tag")
    public void tag(@AuthenticationPrincipal Jwt u,@PathVariable UUID id,@RequestBody Tag input) {
        policy.profile(u);
        Policy.require(input.tag!=null && input.tag.length()<=32);
        Policy.allowed(db.sql("update members set tag=? where gid=? and uid=? and exists(select from circles where id=gid and not disabled)")
            .params(input.tag.strip(),id,u.getSubject()).update()==1);
    }

    @PostMapping("/{id}/invite")
    public void invite(@AuthenticationPrincipal Jwt u,@PathVariable UUID id,@RequestBody Contact input){
        Group g=group(u,id); Policy.allowed(g.owner.equals(u.getSubject()));
        Policy.require(input.contact!=null&&!input.contact.isBlank()&&g.members.size()<g.rules.capacity());
        sendInvitation(id,input.contact.strip());
    }

    private void sendInvitation(UUID id,String contact) {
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
        List<Member> members = db.sql("select uid,name,membership,tag from members where gid=? order by uid")
            .param(id).query(Member.class).list();
        if (members.stream().noneMatch(m -> m.uid.equals(user.getSubject())))
            throw new ResponseStatusException(FORBIDDEN);
        return db.sql("select * from circles where id=?").param(id).query((rs,i) -> {
            String owner = rs.getString("owner");
            UUID invite = owner.equals(user.getSubject()) ? rs.getObject("invite",UUID.class) : null;
            Policy.allowed(!rs.getBoolean("disabled"));
            return new Group(id,rs.getString("name"),owner,invite,members,policy.read(rs.getString("scope")),rs.getString("icon"),rs.getBoolean("restricted"));
        }).single();
    }

    @PostMapping
    @Transactional
    public Group create(@AuthenticationPrincipal Jwt user, @RequestBody CreateGroup input) {
        if (input.name == null || input.name.isBlank() || input.name.length()>60)
            throw new ResponseStatusException(BAD_REQUEST);
        UUID invite = UUID.randomUUID();
        db.sql("insert into circles(id,name,owner,invite,scope) values (?,?,?,?,?)")
            .params(UUID.randomUUID(),input.name.strip(),user.getSubject(),invite,policy.profile(user).scope()).update();
        Group created = join(user,invite);
        Set<String> invitees = input.invitees == null ? Set.of() : input.invitees;
        Set<String> contacts = input.contacts == null ? Set.of() : input.contacts;
        Policy.require(invitees.size() + contacts.size() < created.rules.capacity());
        if (!invitees.isEmpty()) {
            // A submitted user ID must belong to a contact visible to the creator.
            int added = db.sql("""
                insert into invitations(id,gid,recipient)
                select gen_random_uuid(),:groupId,p.uid from profiles p
                where p.uid in (:ids) and not p.blocked and p.uid<>:owner
                  and exists (
                    select 1 from members mine join members peer using (gid)
                    join circles c on c.id=mine.gid and not c.disabled
                    where mine.uid=:owner and not mine.archived and peer.uid=p.uid
                  )
                """).param("groupId",created.id).param("ids",invitees)
                    .param("owner",user.getSubject()).update();
            Policy.require(added == invitees.size());
        }
        for (String contact : contacts) {
            Policy.require(contact != null && contact.length() <= 254 &&
                contact.matches("(?:[+][0-9]{7,15}|[^@\\s,;]+@[^@\\s,;]+[.][^@\\s,;]+)"));
            sendInvitation(created.id,contact);
        }
        return created;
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

    @DeleteMapping("/{id}")
    @Transactional
    @ResponseStatus(NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt user,@PathVariable UUID id) {
        policy.profile(user);
        // Serialize against joining, transfer of ownership and concurrent deletion.
        var owner=db.sql("select owner from circles where id=? and not disabled for update")
            .param(id).query(String.class).optional().orElseThrow(()->new ResponseStatusException(NOT_FOUND));
        Policy.allowed(owner.equals(user.getSubject()));
        db.sql("delete from invitations where gid=?").param(id).update();
        db.sql("delete from group_messages where gid=?").param(id).update();
        // Existing triggers publish MemberRemoved for each membership, revoking live location.
        db.sql("delete from members where gid=?").param(id).update();
        db.sql("delete from circles where id=?").param(id).update();
        db.sql("insert into outbox(kind,gid,uid) values ('GroupDeleted',?,?)")
            .params(id,user.getSubject()).update();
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
