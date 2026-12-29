package com.circleup.calls;

import java.util.List;
import java.util.UUID;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

record RoomAccess(String uid, boolean direct, List<String> members) {
    private static final RestClient client = RestClient.create();

    record Profile(String uid) {}
    static String subject(String groups, String authorization) {
        var profile = client.get().uri(groups+"/api/groups/profile")
            .header("Authorization",authorization).retrieve()
            .onStatus(status -> status.isError(),(request,response) -> {
                throw new ResponseStatusException(response.getStatusCode());
            }).body(Profile.class);
        if (profile == null || profile.uid() == null) throw new ResponseStatusException(UNAUTHORIZED);
        return profile.uid();
    }

    static RoomAccess require(String chat, UUID room, String authorization) {
        if (authorization == null) throw new ResponseStatusException(UNAUTHORIZED);
        return client.get().uri(chat+"/api/chat/{room}/access",room)
            .header("Authorization",authorization).retrieve()
            .onStatus(status -> status.isError(),(request,response) -> {
                throw new ResponseStatusException(response.getStatusCode());
            }).body(RoomAccess.class);
    }
}
