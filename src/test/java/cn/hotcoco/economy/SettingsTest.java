package cn.hotcoco.economy;

import cn.hotcoco.economy.config.Settings;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class SettingsTest {
    static String defaults() throws IOException {
        try (var in = SettingsTest.class.getResourceAsStream("/config.yml")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test void freshInstallSupportsEditableCurrenciesAndRejectsUnsafeEdits() throws Exception {
        String yaml = defaults();
        Settings config = Settings.read(yaml);
        assertEquals("coin", config.defaultCurrency("world"));
        assertEquals(10000, config.currencies().get("coin").initial());
        assertFalse(config.currencies().get("point").transferable());
        assertEquals("point", Settings.read(yaml.replace("world-defaults: {}", "world-defaults: {arena: point}")).defaultCurrency("arena"));
        assertThrows(IllegalArgumentException.class, () -> Settings.read(yaml.replace("decimals: 2", "decimals: 7")));
        assertThrows(IllegalArgumentException.class, () -> Settings.read(yaml.replace("transferable: false", "transferable: maybe")));
        assertThrows(IllegalArgumentException.class, () -> Settings.read(yaml + "\ndefault-currency: point\n"));
    }
}
