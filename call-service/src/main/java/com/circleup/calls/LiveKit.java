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
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final ObjectMapper json;
    @Value("${LIVEKIT_INTERNAL_URL:}")
    private String internalUrl = "";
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
        return JWT.create().withIssuer(key).withSubject(identity).withIssuedAt(now).withNotBefore(now.minusSeconds(10))
                .withExpiresAt(now.plusSeconds(120)).withClaim("video", grant)
                .sign(Algorithm.HMAC256(secret));
    }

    public record Connection(String url, String token) {}

    Connection ticket(Call call, long user) {
        // AUDIO is the initial mode. Camera capture still requires an explicit local action.
        var sources = List.of("microphone","camera","screen_share");
        String token = sign(Long.toString(user), Map.of("room", room(call.id()), "roomJoin", true,
                "canSubscribe", true, "canPublish", true, "canPublishData", true, "canPublishSources", sources));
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
        String endpoint = (internalUrl.isBlank() ? url : internalUrl).replaceFirst("^ws", "http") + "/twirp/livekit.RoomService/" + action;
        try {
            var req = HttpRequest.newBuilder(URI.create(endpoint)).timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + auth).header("Content-Type","application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            var result = client.send(req, HttpResponse.BodyHandlers.ofString());
            int status = result.statusCode();
            String bodyText = result.body().stripLeading();
            if (status == 200 && bodyText.startsWith("{") && json.readTree(bodyText).isObject()) return;
            if (!action.equals("CreateRoom") && status == 404 && bodyText.startsWith("{") &&
                    "not_found".equals(json.readTree(bodyText).path("code").asText())) return;
            String hint = switch (status) {
                case 401, 403 -> "Access denied. Check the project URL, matching API key and secret, and Windows clock.";
                case 404, 301, 302, 307, 308 -> "Check the wss:// project URL in LiveKit Cloud.";
                case 429 -> "Check your LiveKit project limits and retry later.";
                default -> "Check the project URL and LiveKit project status.";
            };
            throw failure(action,"HTTP " + status + ". " + hint);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(action,"Request interrupted.");
        } catch (HttpTimeoutException e) {
            throw failure(action,"Timed out. Check your network or try another connection.");
        } catch (javax.net.ssl.SSLException e) {
            throw failure(action,"TLS connection failed. Check the project URL, Java trust settings and Windows clock.");
        } catch (java.net.ConnectException e) {
            throw failure(action,"Cannot reach the project. Check the project URL and network.");
        } catch (IOException e) {
            throw failure(action,"Communication failed (" + e.getClass().getSimpleName() + "). Check your connection.");
        }
    }

    // A dependency error has its own JSON response. Never echo provider bodies, keys or JWTs.
    private ResponseStatusException failure(String action, String detail) {
        String reason = "LiveKit " + action + ": " + detail;
        System.getLogger("circleup.livekit").log(System.Logger.Level.WARNING,reason);
        return new ResponseStatusException(FAILED_DEPENDENCY,reason);
    }
}
