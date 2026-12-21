package dev.circle;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
class LedgerTest {
 @Test void amounts(){
    assertArrayEquals(new long[]{10,90},Ledger.shares(100,"amount",List.of("0.10","0.90"),2));
    assertThrows(IllegalArgumentException.class,()->Ledger.shares(100,"amount",List.of("1","1"),2));
 }
 @Test void percentages(){
    assertArrayEquals(new long[]{33,33,34},Ledger.shares(100,"percent",List.of("33.33","33.33","33.34"),3));
    assertThrows(IllegalArgumentException.class,()->Ledger.shares(100,"percent",List.of("20","20"),2));
    assertArrayEquals(new long[]{334,333,333},Ledger.shares(1000,"equal",null,3));
 }
}
