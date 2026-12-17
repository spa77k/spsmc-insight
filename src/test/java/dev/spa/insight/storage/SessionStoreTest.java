package dev.spa.insight.storage;

import dev.spa.insight.model.LiveSession;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SessionStoreTest {
    private static final UUID PLAYER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    @TempDir Path folder;
    Database database;

    @BeforeEach void setUp() throws Exception {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getDataFolder()).thenReturn(folder.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        database = new Database(plugin);
        database.connect();
    }

    @AfterEach void close() {
        database.close();
    }

    private void execute(String sql) throws SQLException {
        try (Statement statement = database.connection().createStatement()) {
            statement.execute(sql);
        }
    }

    @Test void failedFlushKeepsDeltaForNextFlush() throws Exception {
        SessionStore store = new SessionStore(database, 10);
        long join = 1_000_000L;
        LiveSession session = new LiveSession(PLAYER, "alice", join, "2026-12-17", "build");
        session.sessionId(store.insert(session));
        session.touch(join + 30_000L, 60_000L);

        // 日別の表が書けない状態でフラッシュを失敗させる。
        execute("ALTER TABLE daily_activity RENAME TO daily_activity_hidden");
        assertThrows(SQLException.class, () -> store.flush(session, join + 40_000L));
        execute("ALTER TABLE daily_activity_hidden RENAME TO daily_activity");

        session.touch(join + 50_000L, 60_000L);
        store.flush(session, join + 60_000L);

        assertEquals(60_000L, database.queryLong("SELECT SUM(playtime_ms) FROM daily_activity"));
        assertEquals(50_000L, database.queryLong("SELECT SUM(active_ms) FROM daily_activity"));

        // 成功したあとは同じ分を二重に足さない。
        store.flush(session, join + 70_000L);
        assertEquals(70_000L, database.queryLong("SELECT SUM(playtime_ms) FROM daily_activity"));
        assertEquals(50_000L, database.queryLong("SELECT SUM(active_ms) FROM daily_activity"));
    }
}
