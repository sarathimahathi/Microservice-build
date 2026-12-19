package com.circleup.calls;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import static org.springframework.http.HttpStatus.*;

@Component
public class LiveKit {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper json;
    private final String url, key, secret;

    LiveKit(ObjectMapper json, @Value("${livekit.url}") String url,
            @Value("${livekit.key}") String key, @Value("${livekit.secret}") String secret) {
        this.json = json;
        this.url = url.replaceAll("/+$", "");
        this.key = key;
        this.secret = secret;
    }

    boolean configured() {
        return !key.isBlank() && !secret.isBlank() && url.matches("wss?://[^/]+");
    }

    private String sign(String identity, Map<String,Object> grant) {
        if (!configured()) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Configure LiveKit URL, key and secret");
        Instant now = Instant.now();
        return JWT.create().withIssuer(key).withSubject(identity).withIssuedAt(now)
                .withExpiresAt(now.plusSeconds(120)).withClaim("video", grant)
                .sign(Algorithm.HMAC256(secret));
    }

    public record Connection(String url, String token) {}

    Connection ticket(Call call, long user) {
        var sources = call.type() == Call.Type.VIDEO ? List.of("microphone","camera") : List.of("microphone");
        String token = sign(Long.toString(user), Map.of("room", room(call.id()), "roomJoin", true,
                "canSubscribe", true, "canPublish", true, "canPublishData", false, "canPublishSources", sources));
        return new Connection(url, token);
    }

    private String room(UUID id) { return "circleup-" + id; }

    // LiveKit RoomService Twirp JSON API. Admin grants stay on the server.
    void ensureRoom(UUID id, int limit) {
        invoke("CreateRoom", Map.of("name",room(id),"max_participants",limit,"empty_timeout",180),
                Map.of("roomCreate",true));
    }

    void disconnect(UUID id, Long user) {
        boolean end = user == null;
        String name = room(id);
        
        var body = end ? Map.of("room", name) : Map.of("room", name, "identity", user.toString());
        invoke(end ? "DeleteRoom" : "RemoveParticipant",body,
                end ? Map.of("roomCreate", true) : Map.of("roomAdmin", true, "room", name));
    }

    private void invoke(String action, Map<String,?> body, Map<String,Object> grant) {
        String auth = sign("circleup-server",grant);
        String endpoint = url.replaceFirst("^ws", "http") + "/twirp/livekit.RoomService/" + action;
        try {
            var req = HttpRequest.newBuilder(URI.create(endpoint)).timeout(Duration.ofSeconds(5))
                    .header("Authorization", "Bearer " + auth).header("Content-Type","application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            var result = client.send(req, HttpResponse.BodyHandlers.ofString());
            if (result.statusCode() == 200 || (!action.equals("CreateRoom") && result.statusCode() == 404 &&
                    "not_found".equals(json.readTree(result.body()).path("code").asText()))) return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // The caller rolls back the database change and can retry.
        }
        throw new ResponseStatusException(BAD_GATEWAY, "LiveKit request failed. Check the server URL and credentials, then retry.");
    }
}
