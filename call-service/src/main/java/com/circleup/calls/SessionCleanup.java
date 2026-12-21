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
            SELECT call_id,user_id FROM call_sessions WHERE left_at IS NULL
            AND (coalesce(media_seen,presence_seen,joined_at) < now()-interval '3 minutes'
                 OR disconnected_at < now()-interval '45 seconds'
                 OR (pending AND joined_at < now()-interval '45 seconds')) LIMIT 100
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
