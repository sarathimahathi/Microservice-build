package com.circleup.events;

import java.time.Instant;
import java.util.UUID;

public record Event(UUID id, String groupId, String organizer, String title,
                    String description, String venue, Instant startsAt, Instant endsAt,
                    int capacity, boolean cancelled, int going, Integer reminderMinutes, java.util.List<Integer> reminders,
                    Instant deadline, String cancellationReason, UUID seriesId, Integer occurrence,
                    String frequency, int waiting) {
    public String getStatus() {
        Instant now = Instant.now();
        if (cancelled) return "CANCELLED";
        if (now.isBefore(startsAt)) return "UPCOMING";
        return now.isBefore(endsAt) ? "ONGOING" : "COMPLETED";
    }
}
