package dev.circle;
import java.util.*;
import java.time.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/location/{id}")
public class Locations {
    private final StringRedisTemplate redis;

    Locations(StringRedisTemplate redis) {
        this.redis = redis;
    }

    // Only a signed-in sender can write this direction of a pair.
    String key(String sender, String recipient) {
        return "direct-location:" + sender + ":" + recipient;
    }

    record Point(double lat,double lng,long until){}
    @PutMapping
    public void update(@PathVariable UUID id,@AuthenticationPrincipal Jwt u,@RequestBody Point point){
        long ttl=point.until-System.currentTimeMillis();
        if(ttl<=0||ttl>28800000||!(Math.abs(point.lat)<=90)||!(Math.abs(point.lng)<=180))
            throw new ResponseStatusException(BAD_REQUEST);
        redis.opsForValue().set(key(u.getSubject(), id.toString()),point.lat+","+point.lng+","+point.until,Duration.ofMillis(ttl));
    }
    @DeleteMapping
    public void stop(@PathVariable UUID id,@AuthenticationPrincipal Jwt u){
        redis.delete(key(u.getSubject(), id.toString()));
    }
    @GetMapping
    public Map<String,Point> list(@PathVariable UUID id,@AuthenticationPrincipal Jwt u){
        String me = u.getSubject();
        String peer = id.toString();
        Map<String,Point> points = new LinkedHashMap<>();
        read(points, "You", key(me, peer));
        if (!me.equals(peer)) read(points, "Contact", key(peer, me));
        return points;
    }

    private void read(Map<String,Point> points, String label, String key) {
        String value = redis.opsForValue().get(key);
        if (value == null) return;
        String[] fields = value.split(",");
        points.put(label, new Point(Double.parseDouble(fields[0]),
            Double.parseDouble(fields[1]), Long.parseLong(fields[2])));
    }
}
