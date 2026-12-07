package dev.spa.insight;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InsightConfigRetiredKeysTest {

    @Test void removesEssentialsKeysAndKeepsOthers() throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString("""
                backfill:
                  use-vanilla-stats: true
                  # EssentialsX の userdata を読む。
                  use-essentials: true
                sources:
                  bolt: true
                  essentials: true
                """);
        assertTrue(InsightConfig.removeRetiredKeys(config));
        String saved = config.saveToString();
        assertFalse(saved.contains("essentials"), saved);
        assertFalse(saved.contains("EssentialsX"), saved);
        assertTrue(config.getBoolean("backfill.use-vanilla-stats"));
        assertTrue(config.getBoolean("sources.bolt"));
        assertFalse(InsightConfig.removeRetiredKeys(config));
    }
}
