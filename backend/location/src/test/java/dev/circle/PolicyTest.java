package dev.circle;

import java.time.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class PolicyTest {
    @Test void limitsForCoordinatesAndExpiry() {
        long now = System.currentTimeMillis();
        assertDoesNotThrow(() -> new Locations.Point(-90d,180d,now+60000).validate());
        assertThrows(ResponseStatusException.class, () -> new Locations.Point(91d,0d,now+60000).validate());
        assertThrows(ResponseStatusException.class, () -> new Locations.Point(0d,0d,now-1).validate());
        assertThrows(ResponseStatusException.class, () -> new Locations.Point(0d,0d,now+32400000).validate());
    }
}
