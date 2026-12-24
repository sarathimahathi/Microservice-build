package dev.circle;

import java.time.Duration;
import java.util.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/chat")
class BackgroundDelivery {
    private static final String PREFIX="circle:outbox:v1:";
    private final StringRedisTemplate redis;
    private final ChatStore store;
    private final Identities identities;
    private final Prekeys prekeys;
    private final ChatSocket socket;

    BackgroundDelivery(StringRedisTemplate redis,ChatStore store,Identities identities,Prekeys prekeys,ChatSocket socket) {
        this.redis=redis;
        this.store=store;
        this.identities=identities;
        this.prekeys=prekeys;
        this.socket=socket;
    }

    @PostMapping("/outbox-ticket")
    Map<String,String> issue(@AuthenticationPrincipal Jwt jwt) {
        String uid=store.user(jwt);
        String token=UUID.randomUUID().toString()+UUID.randomUUID();
        redis.opsForValue().set(PREFIX+token,uid,Duration.ofHours(24));
        return Map.of("token",token);
    }

    // No login token, message history, backup access or device registration.
    // Membership and blocked status are checked again for every operation.
    @PostMapping("/background")
    Map<String,Object> deliver(@RequestHeader("X-Circle-Outbox") String token,
            @RequestParam String action,@RequestParam(required=false) UUID room,
            @RequestParam(required=false) UUID request,@RequestParam(required=false) String roster,
            @RequestParam(required=false) String body,@RequestParam(required=false) MultipartFile file)
            throws java.io.IOException {
        if(!token.matches("[a-f0-9-]{72}")) throw new ResponseStatusException(UNAUTHORIZED);
        String uid=redis.opsForValue().get(PREFIX+token);
        if(uid==null) throw new ResponseStatusException(UNAUTHORIZED);
        if("revoke".equals(action)) {
            redis.delete(PREFIX+token);
            return Map.of();
        }
        if(room==null || request==null) throw new ResponseStatusException(BAD_REQUEST);
        var members=store.audience(room,uid);
        if(!store.sent(room,uid,request).isEmpty()) return Map.of("sent",true);
        if("prepare".equals(action)) {
            String current=String.join(",",members.stream().map(ChatStore.Person::uid).sorted().toList());
            if(!current.equals(roster)) throw new ResponseStatusException(CONFLICT);
            return Map.of("people",identities.keysFor(uid,room),"slots",prekeys.claimFor(uid,room));
        }
        if(!"send".equals(action)) throw new ResponseStatusException(BAD_REQUEST);
        ChatStore.FileData data=null;
        if(file!=null) {
            if(!"application/octet-stream".equals(file.getContentType()) || file.isEmpty() || file.getSize()>8650752)
                throw new ResponseStatusException(UNSUPPORTED_MEDIA_TYPE);
            data=new ChatStore.FileData("attachment.pgp","application/octet-stream",file.getBytes());
        }
        socket.publish(store.send(room,uid,body,data,request));
        return Map.of("sent",true);
    }
}
