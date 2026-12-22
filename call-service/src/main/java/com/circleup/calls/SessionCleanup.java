package com.circleup.calls;

import java.util.UUID;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@EnableScheduling
class SessionCleanup {
    private final CallRepository repo;
    private final CallService service;

    SessionCleanup(CallRepository repo, CallService service) {
        this.repo = repo;
        this.service = service;
    }

    @Scheduled(fixedDelay=5000)
    public void cleanup() {
        var stale = repo.db().queryForList("""
            SELECT s.call_id,s.user_id FROM call_sessions s JOIN call_rooms r ON r.id=s.call_id WHERE s.left_at IS NULL AND r.ended_at IS NULL
            AND (coalesce(s.media_seen,s.presence_seen,s.joined_at) < now()-interval '3 minutes'
                 OR disconnected_at < now()-interval '45 seconds'
                 OR (pending AND joined_at < now()-interval '45 seconds')
                 OR (r.answered_at IS NULL AND r.started_at <= now()-interval '45 seconds')) LIMIT 100
            """);
        for (var row : stale) {
            try {
                service.expire((UUID)row.get("call_id"),(Long)row.get("user_id"));
            } catch (ResponseStatusException e) {
                // Retry on the next pass if LiveKit is unavailable.
                System.getLogger("calls").log(System.Logger.Level.WARNING,e.getReason());
            }
        }
    }
}
