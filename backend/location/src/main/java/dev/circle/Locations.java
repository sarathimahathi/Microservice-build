package dev.circle;
import java.util.*;
import java.time.*;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/activity/{id}/locations")
public class Locations {
    private final GroupsClient groups;
    private final StringRedisTemplate redis;
    private final KafkaTemplate<String,String> kafka;

    Locations(GroupsClient groups, StringRedisTemplate redis, KafkaTemplate<String,String> kafka) {
        this.groups = groups;
        this.redis = redis;
        this.kafka = kafka;
    }

    // Only the group ID and change type leave Redis. Members fetch coordinates separately.
    private void notifyMap(UUID id) {
        kafka.send("circle", id.toString(), id + ":location");
    }

    record Point(double lat,double lng,long until){}
    String key(UUID id,String uid){return "location:"+id+":"+uid;}
    @PutMapping
    public void update(@PathVariable UUID id,@AuthenticationPrincipal Jwt u,@RequestBody Point point){
        if(!groups.check(id,u).rules().pins())throw new ResponseStatusException(FORBIDDEN);
        long ttl=point.until-System.currentTimeMillis();
        if(ttl<=0||ttl>28800000||!(Math.abs(point.lat)<=90)||!(Math.abs(point.lng)<=180))
            throw new ResponseStatusException(BAD_REQUEST);
        redis.opsForValue().set(key(id,u.getSubject()),point.lat+","+point.lng+","+point.until,Duration.ofMillis(ttl));
        notifyMap(id);
    }
    @DeleteMapping
    public void stop(@PathVariable UUID id,@AuthenticationPrincipal Jwt u){
        if(redis.delete(key(id,u.getSubject())))notifyMap(id);
    }
    @GetMapping
    public Map<String,Point> list(@PathVariable UUID id,@AuthenticationPrincipal Jwt u){
        var group=groups.check(id,u);
        Map<String,Point> result=new HashMap<>();
        if(!group.rules().pins())return result;
        for(var person:group.members()){
            String value=redis.opsForValue().get(key(id,person.uid()));
            if(value==null)continue;
            String[] parts=value.split(",");
            result.put(person.name(),new Point(Double.parseDouble(parts[0]),Double.parseDouble(parts[1]),Long.parseLong(parts[2])));
        }
        return result;
    }
}
