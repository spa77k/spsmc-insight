package dev.spa.insight.tracking;

import dev.spa.insight.InsightConfig;
import dev.spa.insight.milestone.MilestoneRecorder;
import dev.spa.insight.model.LiveSession;
import dev.spa.insight.storage.PlayerStore;
import dev.spa.insight.storage.SessionStore;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SessionTrackerTest {
    private static final UUID RECORDED = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PENDING = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Test void closeAllSkipsSessionsWithoutRow() throws Exception {
        SessionStore sessions = mock(SessionStore.class);
        PlayerStore players = mock(PlayerStore.class);
        SessionTracker tracker = new SessionTracker(null, players, sessions, mock(MilestoneRecorder.class),
                new InsightConfig(new YamlConfiguration()), mock(ExecutorService.class), Logger.getAnonymousLogger());
        LiveSession recorded = new LiveSession(RECORDED, "a", System.currentTimeMillis() - 1000L, "d", "w");
        recorded.sessionId(5L);
        LiveSession pending = new LiveSession(PENDING, "b", System.currentTimeMillis() - 1000L, "d", "w");
        tracker.live().put(RECORDED, recorded);
        tracker.live().put(PENDING, pending);

        tracker.flushAndCloseAll("server_stop");

        verify(sessions).finish(eq(recorded), anyLong(), eq("server_stop"));
        verify(players).addTotals(eq(RECORDED), anyLong(), anyLong(), anyLong());
        verify(sessions, never()).finish(eq(pending), anyLong(), anyString());
        verify(players, never()).addTotals(eq(PENDING), anyLong(), anyLong(), anyLong());
        assertTrue(tracker.live().isEmpty());
    }

    @Test void flushAllNowWritesOnCallingThread() throws Exception {
        SessionStore sessions = mock(SessionStore.class);
        ExecutorService writer = mock(ExecutorService.class);
        SessionTracker tracker = new SessionTracker(null, mock(PlayerStore.class), sessions,
                mock(MilestoneRecorder.class), new InsightConfig(new YamlConfiguration()), writer,
                Logger.getAnonymousLogger());
        LiveSession recorded = new LiveSession(RECORDED, "a", System.currentTimeMillis(), "d", "w");
        recorded.sessionId(1L);
        tracker.live().put(RECORDED, recorded);

        tracker.flushAllNow();

        verify(sessions).flush(eq(recorded), anyLong());
        verifyNoInteractions(writer);
    }
}
