package dev.circle;

import java.util.*;
import java.time.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/location/{id}")
public class Locations {
    private final GroupsClient groups;
    private final StringRedisTemplate redis;
    private final JdbcClient db;
    private final LocationSocket socket;
    private final ObjectMapper json;

    Locations(GroupsClient groups, StringRedisTemplate redis, JdbcClient db, LocationSocket socket, ObjectMapper json) {
        this.groups = groups;
        this.redis = redis;
        this.db = db;
        this.socket = socket;
        this.json = json;
    }

    record Point(Double lat, Double lng, long until) {
        Duration validate() {
            long ttl = until - System.currentTimeMillis();
            if (ttl<=0 || ttl>28800000 || lat==null || lng==null || !(Math.abs(lat)<=90 && Math.abs(lng)<=180))
                throw new ResponseStatusException(BAD_REQUEST);
            return Duration.ofMillis(ttl);
        }
        OffsetDateTime expiry() { return Instant.ofEpochMilli(until).atOffset(ZoneOffset.UTC); }
    }

    String key(UUID membership) { return "share:" + membership; }

    @PutMapping
    public void update(@PathVariable UUID id, @AuthenticationPrincipal Jwt u, @RequestBody Point point) {
        UUID member = groups.check(id,u).membership(u);
        Duration ttl = point.validate();
        db.sql("""
            insert into sessions(membership,gid,uid,expires_at) values (?,?,?,?)
            on conflict(membership) do update set expires_at=excluded.expires_at, updated_at=clock_timestamp()
            """).params(member,id,u.getSubject(),point.expiry()).update();
        redis.opsForValue().set(key(member),point.lat+","+point.lng+","+point.until,ttl);
        socket.changed(id);
    }

    @PostMapping("/pins")
    public void pin(@PathVariable UUID id, @AuthenticationPrincipal Jwt u, @RequestBody Point point) {
        UUID member = groups.check(id,u).membership(u);
        point.validate();
        db.sql("""
            insert into pins(membership,gid,uid,lat,lng,expires_at) values (?,?,?,?,?,?)
            on conflict(membership) do update set lat=excluded.lat,lng=excluded.lng,
                expires_at=excluded.expires_at, updated_at=clock_timestamp()
            """).params(member,id,u.getSubject(),point.lat,point.lng,point.expiry()).update();
        socket.changed(id);
    }

    @DeleteMapping("/pins")
    public void clearPin(@PathVariable UUID id, @AuthenticationPrincipal Jwt u) {
        db.sql("delete from pins where gid=? and uid=?").params(id,u.getSubject()).update();
        socket.changed(id);
    }

    @DeleteMapping
    public void stop(@PathVariable UUID id, @AuthenticationPrincipal Jwt u) {
        db.sql("delete from sessions where gid=? and uid=? returning membership")
            .params(id,u.getSubject()).query(UUID.class).list().forEach(m -> redis.delete(key(m)));
        socket.changed(id);
    }

    @GetMapping
    public Map<String,Point> list(@PathVariable UUID id, @AuthenticationPrincipal Jwt u) {
        var group = groups.check(id,u);
        Map<String,Point> result = new LinkedHashMap<>();
        var active = db.sql("select membership from sessions where gid=? and expires_at>now()")
            .param(id).query(UUID.class).list();
        var pins = db.sql("select * from pins where gid=? and expires_at>now()")
            .param(id).query((rs,i) -> Map.entry(rs.getObject("membership",UUID.class),
                new Point(rs.getDouble("lat"),rs.getDouble("lng"),rs.getTimestamp("expires_at").getTime()))).list();
        for (var person : group.members()) {
            String name = person.name();
            if (result.containsKey(name) || result.containsKey(name+" (pin)")) name += " "+person.uid();
            for (var pin : pins)
                if (person.membership().equals(pin.getKey())) result.put(name+" (pin)",pin.getValue());
            if (!active.contains(person.membership())) continue;
            String value = redis.opsForValue().get(key(person.membership()));
            if (value == null) continue;
            String[] parts = value.split(",");
            long until = Long.parseLong(parts[2]);
            if (until>System.currentTimeMillis())
                result.put(name,new Point(Double.valueOf(parts[0]),Double.valueOf(parts[1]),until));
        }
        return result;
    }

    @Scheduled(fixedDelay=1000)
    void expire() { revoke("expires_at<=now()"); }

    @KafkaListener(topics="circle-domain",groupId="location-v1")
    void event(String message) throws Exception {
        var e = json.readTree(message);
        switch (e.path("kind").asText()) {
            case "MemberRemoved" -> revoke("membership=?",UUID.fromString(e.get("membership").asText()));
            case "Suspended" -> revoke("uid=? and updated_at<=?",e.get("uid").asText(),
                OffsetDateTime.parse(e.get("created_at").asText()));
            case "GroupDisabled" -> revoke("gid=? and updated_at<=?",UUID.fromString(e.get("gid").asText()),
                OffsetDateTime.parse(e.get("created_at").asText()));
        }
    }

    record Removed(UUID gid, UUID membership) {}

    // Only fixed SQL predicates above are used. Replaying a deletion is harmless.
    private void revoke(String condition, Object... params) {
        Set<UUID> changed = new HashSet<>();
        for (String table : List.of("sessions","pins")) {
            var removed = db.sql("delete from "+table+" where "+condition+" returning gid,membership")
                .params(params).query(Removed.class).list();
            for (Removed row : removed) {
                if (table.equals("sessions")) redis.delete(key(row.membership));
                changed.add(row.gid);
            }
        }
        changed.forEach(socket::changed);
    }
}
