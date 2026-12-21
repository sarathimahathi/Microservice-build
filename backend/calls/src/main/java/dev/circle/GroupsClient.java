package dev.circle;

import java.util.*;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.FORBIDDEN;

// The Groups API owns membership and rules. Forward the caller's signed identity.
@Component
class GroupsClient {
    private final RestClient groups = RestClient.create("http://groups:8082/api/groups");
    record Member(String uid, String name) {}
    record Group(List<Member> members, Rules rules) {}
    record Rules(int minimum, boolean calls, int participants, int minutes) {}

    Group check(UUID id, Jwt user) {
        // Forward the same signed token. Groups decides who belongs here.
        Group result=groups.get().uri("/"+id).headers(h -> h.setBearerAuth(user.getTokenValue()))
            .retrieve().onStatus(status -> status.is4xxClientError(), (req,res) -> {
                throw new ResponseStatusException(FORBIDDEN);
            }).body(Group.class);
        if(result==null||result.members.size()<result.rules.minimum)throw new ResponseStatusException(FORBIDDEN);
        return result;
    }

    // Only the signed-in member's groups are eligible for call alerts.
    record Summary(UUID id,Rules rules,List<Member> members){}
    List<UUID> eligible(Jwt user) {
        Summary[] list=groups.get().headers(h->h.setBearerAuth(user.getTokenValue()))
            .retrieve().body(Summary[].class);
        return Arrays.stream(list).filter(g->g.rules.calls&&g.members.size()>=g.rules.minimum)
            .map(Summary::id).toList();
    }
}
