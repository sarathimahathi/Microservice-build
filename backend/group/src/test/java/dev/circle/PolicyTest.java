package dev.circle;

import java.time.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class PolicyTest {
    @Test void birthdayChangesEligibility() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        assertEquals(13, Policy.age(today.minusYears(13)));
        assertEquals(12, Policy.age(today.minusYears(13).plusDays(1)));
    }
}
