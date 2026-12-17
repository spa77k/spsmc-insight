package dev.spa.insight.source;

import dev.spa.insight.milestone.Milestones;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * メインスレッド限定の相手は capture で写し、collect（書き込みスレッド）は写しだけを読む。
 */
class MainThreadCaptureTest {
    private static final UUID A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID B = UUID.fromString("22222222-2222-2222-2222-222222222222");

    static final class Sink implements SourceAdapter.Sink {
        final Map<String, Object> values = new HashMap<>();
        final List<String> milestones = new ArrayList<>();

        @Override public Collection<UUID> targets() { return List.of(A, B); }
        @Override public long now() { return 1L; }
        @Override public void value(UUID uuid, String key, Object value) { values.put(uuid + "/" + key, value); }
        @Override public void milestone(UUID uuid, String key, long at, String detail) { milestones.add(uuid + "/" + key); }
    }

    public static final class FakeLandApi {
        public long totalArea(UUID uuid) { return uuid.equals(A) ? 256L : 0L; }
        public Collection<String> landsOf(UUID uuid) { return uuid.equals(A) ? List.of("home") : List.of(); }
    }

    @Test void spaLockCollectsCapturedCopyOnly() {
        PluginApiSources.SpaLock lock = new PluginApiSources.SpaLock();
        Sink before = new Sink();
        lock.collect(before);
        assertTrue(before.values.isEmpty(), "写しが無ければ相手を読まない");

        Map<UUID, Integer> live = new HashMap<>(Map.of(A, 3));
        lock.capture(live);
        live.put(A, 99);
        live.put(B, 7);

        Sink sink = new Sink();
        lock.collect(sink);
        assertEquals(3, sink.values.get(A + "/protections"));
        assertEquals(0, sink.values.get(B + "/protections"));
        assertEquals(List.of(A + "/" + Milestones.FIRST_LOCK), sink.milestones);
    }

    @Test void spaGuardCollectsCapturedValues() {
        PluginApiSources.SpaGuard guard = new PluginApiSources.SpaGuard();
        guard.capture(new FakeLandApi(), List.of(A, B));
        Sink sink = new Sink();
        guard.collect(sink);
        assertEquals(256L, sink.values.get(A + "/land_area"));
        assertEquals(1, sink.values.get(A + "/claims"));
        assertEquals(0, sink.values.get(B + "/claims"));
        assertEquals(List.of(A + "/" + Milestones.FIRST_CLAIM), sink.milestones);

        guard.capture(null, List.of(A, B));
        Sink cleared = new Sink();
        guard.collect(cleared);
        assertTrue(cleared.values.isEmpty(), "取れなかった周回は古い写しを使わない");
    }

    @Test void multiverseCollectsCapturedPlaces() {
        Player player = mock(Player.class);
        World world = mock(World.class);
        when(world.getName()).thenReturn("build");
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(player.getWorld()).thenReturn(world);

        PluginApiSources.Multiverse multiverse = new PluginApiSources.Multiverse();
        multiverse.capture(List.of(A, B), uuid -> uuid.equals(A) ? player : null);
        Sink sink = new Sink();
        multiverse.collect(sink);
        assertEquals("build", sink.values.get(A + "/current_world"));
        assertEquals("NORMAL", sink.values.get(A + "/current_environment"));
        assertFalse(sink.values.containsKey(B + "/current_world"));
    }
}
