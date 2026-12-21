package com.circleup.calls;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class LiveKitWebhook {
    private final JdbcTemplate db;
    private final CallService calls;
    private final ObjectMapper json;
    private final String key,secret;

    LiveKitWebhook(JdbcTemplate db,CallService calls,ObjectMapper json,
            @Value("${livekit.key}") String key,@Value("${livekit.secret}") String secret) {
        this.db=db;
        this.calls=calls;
        this.json=json;
        this.key=key;
        this.secret=secret;
    }

    @PostMapping("/api/v1/livekit/webhook")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional(rollbackFor=Exception.class)
    public void receive(@RequestHeader(value="Authorization",defaultValue="") String auth,
                        @RequestBody byte[] bytes) throws Exception {
        var denied=new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid webhook");
        if(key.isBlank() || secret.isBlank()) throw denied;
        try {
            var jwt=JWT.require(Algorithm.HMAC256(secret)).withIssuer(key).build()
                    .verify(auth.replaceFirst("^Bearer ",""));
            String digest=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes));
            if(jwt.getExpiresAt()==null || !digest.equals(jwt.getClaim("sha256").asString())) throw denied;
        } catch(JWTVerificationException e) { throw denied; }
        var event=json.readTree(bytes);
        String name=event.path("room").path("name").asText();
        String type=event.path("event").asText();
        if(!name.matches("circleup-[a-f0-9-]{36}") || event.path("id").asText().isBlank()) return;
        UUID id=UUID.fromString(name.substring(9));
        if(db.queryForList("SELECT id FROM call_rooms WHERE id=? AND ended_at IS NULL FOR UPDATE",id).isEmpty()) return;
        if(db.update("INSERT INTO livekit_receipts(event_id) VALUES (?) ON CONFLICT DO NOTHING",event.path("id").asText())==0) return;
        if(type.equals("room_finished")) { calls.finishedByProvider(id); return; }
        var person=event.path("participant");
        String sid=person.path("sid").asText();
        long user=person.path("identity").asLong();
        long time=event.path("createdAt").asLong(event.path("created_at").asLong());
        if(sid.isBlank() || user<=0 || time<=0) return;
        if(type.equals("participant_joined")) {
            db.update("""
                UPDATE call_sessions SET media_sid=?,disconnected_at=NULL,media_seen=clock_timestamp(),webhook_at=?
                WHERE call_id=? AND user_id=? AND left_at IS NULL AND NOT pending AND webhook_at<=?
                AND date_trunc('second',joined_at)<=to_timestamp(?)
                """,sid,time,id,user,time,time);
        } else if(type.equals("participant_left") || type.equals("participant_connection_aborted")) {
            db.update("""
                UPDATE call_sessions SET disconnected_at=clock_timestamp(),webhook_at=?
                WHERE call_id=? AND user_id=? AND left_at IS NULL AND NOT pending AND webhook_at<=?
                AND (media_sid IS NULL OR media_sid=?) AND date_trunc('second',joined_at)<=to_timestamp(?)
                """,time,id,user,time,sid,time);
        }
    }
}
