package com.circleup.calls;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record Call(UUID id, long groupId, long hostId, Type type, Instant startedAt,
                   Instant endedAt, Map<Long, Boolean> mutedByUser, Long recipientId, Instant answeredAt, String outcome, int capacity) {
    public enum Type { AUDIO, VIDEO }

    public Call {
        mutedByUser = Map.copyOf(mutedByUser);
    }

    public boolean isActive() {
        return endedAt == null;
    }
}
