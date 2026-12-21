package cn.hotcoco.economy;

import cn.hotcoco.economy.api.Currency;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CurrencyTest {
    @Test void amountsHaveAnExactSmallestUnit() {
        var coin = new Currency("coin", "金币", 2, 1000, 50000, true, 1, 50000, true, true);
        assertEquals(1234L, coin.parse("12.34"));
        assertEquals("12.30 金币", coin.format(1230));
        for (String invalid : new String[]{"-1", "+1", "NaN", "2e3", "0.001", "92233720368547758.08", ""}) {
            assertThrows(IllegalArgumentException.class, () -> coin.parse(invalid), invalid);
        }
    }
}
