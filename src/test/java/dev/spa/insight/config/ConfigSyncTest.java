package dev.spa.insight.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ConfigSyncTest {

    private static YamlConfiguration yaml(String text) throws Exception {
        return ConfigSync.load(new StringReader(text));
    }

    private static String key(String dotted) {
        return dotted.replace('.', '\u001F');
    }

    @Test void addsMissingWithCommentsAndRemovesUnknownKeepingValues() throws Exception {
        YamlConfiguration current = yaml("""
                price: 5
                old-key: true
                shop:
                  open: false
                  legacy: 1
                """);
        YamlConfiguration defaults = yaml("""
                price: 1
                # 新しい項目の説明
                tax: 0.1
                shop:
                  open: true
                  hours:
                    start: 9
                """);
        ConfigSync.Result result = ConfigSync.sync(current, defaults);
        assertEquals(List.of(key("tax"), key("shop.hours.start")), result.added());
        assertEquals(List.of(key("old-key"), key("shop.legacy")), List.copyOf(result.removed().keySet()));
        assertEquals(5, current.getInt("price"));
        assertFalse(current.getBoolean(key("shop.open")));
        assertEquals(9, current.getInt(key("shop.hours.start")));
        String saved = current.saveToString();
        assertTrue(saved.contains("# 新しい項目の説明"), saved);
        assertFalse(saved.contains("old-key"), saved);
    }

    @Test void leavesFreeSectionsAlone() throws Exception {
        YamlConfiguration current = yaml("""
                arenas:
                  mine:
                    x: 1
                games:
                  tntrun:
                    maps:
                      custom: {}
                    speed: 2
                """);
        YamlConfiguration defaults = yaml("""
                arenas:
                  example:
                    x: 0
                games:
                  tntrun:
                    maps:
                      sample: {}
                    speed: 1
                    lives: 3
                quests: {}
                """);
        ConfigSync.Result result = ConfigSync.sync(current, defaults, "arenas", "games.*.maps", "quests");
        assertTrue(current.contains(key("arenas.mine.x")));
        assertFalse(current.contains(key("arenas.example")));
        assertTrue(current.contains(key("games.tntrun.maps.custom")));
        assertFalse(current.contains(key("games.tntrun.maps.sample")));
        assertEquals(3, current.getInt(key("games.tntrun.lives")));
        assertTrue(current.isConfigurationSection("quests"));
        assertTrue(result.removed().isEmpty());
    }

    @Test void addsWholeFreeSectionWhenMissing() throws Exception {
        YamlConfiguration current = yaml("price: 1\n");
        YamlConfiguration defaults = yaml("price: 1\narenas:\n  example:\n    x: 0\n");
        ConfigSync.sync(current, defaults, "arenas");
        assertEquals(0, current.getInt(key("arenas.example.x"), -1));
    }

    @Test void keepsFreeSectionMissingFromDefaults() throws Exception {
        YamlConfiguration current = yaml("npcs:\n  yumori:\n    name: a\nold: 1\n");
        ConfigSync.Result result = ConfigSync.sync(current, yaml("price: 1\n"), "npcs");
        assertEquals("a", current.getString(key("npcs.yumori.name")));
        assertEquals(List.of("old"), List.copyOf(result.removed().keySet()));
    }

    @Test void keepsDottedKeysAndShapeConflicts() throws Exception {
        YamlConfiguration current = yaml("""
                rates:
                  "1.5": 2
                mode: simple
                """);
        YamlConfiguration defaults = yaml("""
                rates:
                  "1.5": 1
                mode:
                  type: advanced
                """);
        ConfigSync.Result result = ConfigSync.sync(current, defaults);
        assertEquals(2, current.getInt(key("rates") + '\u001F' + "1.5"));
        assertEquals("simple", current.getString("mode"));
        assertEquals(List.of("mode"), result.conflicts());
        assertFalse(result.changed());
    }

    @Test void noChangeWhenAligned() throws Exception {
        YamlConfiguration current = yaml("a: 1\nb:\n  c: [x, y]\n");
        assertFalse(ConfigSync.sync(current, yaml("a: 2\nb:\n  c: []\n")).changed());
    }

    @Test void textKeepsLayoutAndComments() throws Exception {
        String current = """
                # 先頭の説明
                shop:
                  open: false
                  items: [a, b]
                  # 古い項目の説明
                  legacy: 1
                rewards:
                  - { material: BREAD, amount: 16 }
                  - { material: TORCH, amount: 32 }
                old: true
                """;
        String defaults = """
                shop:
                  open: true
                  # 開店時刻
                  hours:
                    start: 9
                  items: []
                rewards: []
                # 税率
                tax: 0.1
                """;
        ConfigSync.Synced synced = ConfigSync.syncText(current, defaults);
        assertTrue(synced.preserved());
        assertEquals("""
                # 先頭の説明
                shop:
                  open: false
                  # 開店時刻
                  hours:
                    start: 9
                  items: [a, b]
                rewards:
                  - { material: BREAD, amount: 16 }
                  - { material: TORCH, amount: 32 }

                # 税率
                tax: 0.1
                """, synced.text());
    }

    @Test void textKeepsListItemMapsAndBlockScalars() throws Exception {
        String current = """
                list:
                - name: a
                  value: 1
                text: |
                  line: not a key
                keep: 1
                """;
        ConfigSync.Synced synced = ConfigSync.syncText(current, "list: []\ntext: x\nkeep: 0\nadd: 2\n");
        assertTrue(synced.preserved());
        assertEquals(List.of("add"), synced.result().added());
        assertTrue(synced.text().contains("  line: not a key"), synced.text());
    }

    @Test void textUnchangedReturnsNull() throws Exception {
        assertNull(ConfigSync.syncText("a: 1\n", "a: 2\n").text());
    }

    @Test void writeAtomicallyReplacesWithoutLeavingTempFiles(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder)
            throws Exception {
        java.nio.file.Path target = folder.resolve("config.yml");
        java.nio.file.Files.writeString(target, "old: 1\n");
        ConfigSync.writeAtomically(target, "new: 2\n");
        assertEquals("new: 2\n", java.nio.file.Files.readString(target));
        try (var files = java.nio.file.Files.list(folder)) {
            assertEquals(List.of(target), files.toList());
        }
    }
}
