package com.circleup.events;

import jakarta.validation.constraints.*;
import java.time.Instant;

public record EventRequest(
    @NotBlank @Size(max=150) String title,
    @Size(max=3000) String description,
    @Size(max=300) String venue,
    @NotNull @Future Instant startsAt,
    @NotNull Instant endsAt,
    @Min(1) @Max(100000) int capacity,
    @Min(1) @Max(43200) Integer reminderMinutes,
    @Size(max=10) java.util.List<@NotNull @Min(1) @Max(43200) Integer> reminders,
    Instant deadline, @Pattern(regexp="DAILY|WEEKLY|MONTHLY") String frequency,
    @Min(1) @Max(52) Integer occurrences, @Size(max=100) String timeZone
) {}
