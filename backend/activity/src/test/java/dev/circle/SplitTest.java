package dev.circle;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplitTest {
    @Test void distributesEveryPaisa() {
        var people = List.of(new Activity.Member("1","A"),new Activity.Member("2","B"),new Activity.Member("3","C"));
        assertArrayEquals(new long[]{334,333,333},Ledger.shares(Ledger.units("10"),"equal",null,people.size()));
        assertThrows(IllegalArgumentException.class, () -> Ledger.units("1.001"));
    }
}
