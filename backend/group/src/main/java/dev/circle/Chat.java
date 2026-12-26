package dev.circle;

import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import static org.springframework.web.bind.annotation.RequestMethod.*;

// Older web clients follow the same-origin redirect, preserving POST bodies.
@RestController
class Chat {
    private final Groups groups;
    Chat(Groups groups) { this.groups=groups; }

    @RequestMapping(value="/api/groups/{id}/messages",method={GET,POST})
    ResponseEntity<Void> redirect(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt,
                                  @RequestParam(required=false) Long before) {
        groups.group(jwt,id);
        String url="/api/chat/"+id+"/messages"+(before==null ? "" : "?before="+before);
        return ResponseEntity.status(307).header("Location",url).build();
    }
}
