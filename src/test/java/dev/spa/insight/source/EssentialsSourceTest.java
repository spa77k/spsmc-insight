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

class EssentialsSourceTest {
    private static final UUID A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID B = UUID.fromString("22222222-2222-2222-2222-222222222222");
    @TempDir Path folder;

    @Test void readsMoneyFromSpaCoinAndHomesFromEssentialsBackup() throws Exception {
        Path essentials = Files.createDirectories(folder.resolve("Essentials/userdata"));
        Path spacoin = Files.createDirectories(folder.resolve("SpaCoin/userdata"));
        Files.writeString(essentials.resolve(A + ".yml"),
                "money: '9999.99'\nlast-account-name: old\nhomes:\n  home:\n    world: build\ntimestamps:\n  logout: 5\n");
        Files.writeString(spacoin.resolve(A + ".yml"), "money: '12.5'\nlast-account-name: 'new'\n");
        Files.writeString(spacoin.resolve(B + ".yml"), "money: '3'\n");

        EssentialsSource source = new EssentialsSource(folder.toFile());
        assertTrue(source.probe().toString().contains("spacoin=2"));
        Map<String, Object> values = collect(source, List.of(A, B));
        assertEquals("12.5", values.get(A + ":money"));
        assertEquals("new", values.get(A + ":last_account_name"));
        assertEquals(1, values.get(A + ":homes"));
        assertEquals(5L, values.get(A + ":last_logout"));
        assertEquals("3", values.get(B + ":money"));
        assertFalse(values.containsKey(B + ":homes"));
    }

    @Test void fallsBackToEssentialsBeforeSwitch() throws Exception {
        Path essentials = Files.createDirectories(folder.resolve("Essentials/userdata"));
        Files.writeString(essentials.resolve(A + ".yml"), "money: '7.25'\n");
        Map<String, Object> values = collect(new EssentialsSource(folder.toFile()), List.of(A));
        assertEquals("7.25", values.get(A + ":money"));
        assertEquals(0, values.get(A + ":homes"));
    }

    private static Map<String, Object> collect(EssentialsSource source, Collection<UUID> targets) {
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
