package dev.spa.insight.source;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PlayerFileSourcesTest {
    private static final UUID A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID B = UUID.fromString("22222222-2222-2222-2222-222222222222");
    @TempDir Path folder;

    @Test void readsMoneyFromSpaCoin() throws Exception {
        Path spacoin = Files.createDirectories(folder.resolve("SpaCoin/userdata"));
        Files.writeString(spacoin.resolve(A + ".yml"), "money: '12.5'\nlast-account-name: 'new'\n");
        SpaCoinSource source = new SpaCoinSource(folder.toFile());
        assertTrue(source.probe().toString().contains("1件"));
        Map<String, Object> values = collect(source, List.of(A, B));
        assertEquals("12.5", values.get(A + ":money"));
        assertEquals("new", values.get(A + ":last_account_name"));
        assertFalse(values.containsKey(B + ":money"));
    }

    @Test void spaCoinUnavailableWithoutFolder() {
        assertFalse(new SpaCoinSource(folder.toFile()).probe().usable());
    }

    @Test void countsHomesFromEcoLifeAssist() throws Exception {
        Path dir = Files.createDirectories(folder.resolve("EcoLifeAssist"));
        Files.writeString(dir.resolve("homes.yml"), "players:\n  " + A + ":\n    name: a\n    homes:\n"
                + "      home:\n        world-name: build\n      mine:\n        world-name: resource\n");
        Map<String, Object> values = collect(new EcoLifeHomesSource(folder.toFile()), List.of(A, B));
        assertEquals(2, values.get(A + ":homes"));
        assertEquals(0, values.get(B + ":homes"));
    }

    private static Map<String, Object> collect(SourceAdapter source, Collection<UUID> targets) throws Exception {
        Map<String, Object> values = new HashMap<>();
        source.collect(new SourceAdapter.Sink() {
            @Override public Collection<UUID> targets() { return targets; }
            @Override public long now() { return 0; }
            @Override public void value(UUID uuid, String key, Object value) { values.put(uuid + ":" + key, value); }
            @Override public void milestone(UUID uuid, String key, long achievedAt, String detail) { }
        });
        return values;
    }
}
