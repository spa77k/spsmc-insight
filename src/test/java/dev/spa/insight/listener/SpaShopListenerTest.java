package dev.spa.insight.listener;

import dev.spa.insight.milestone.MilestoneRecorder;
import dev.spa.insight.milestone.Milestones;
import dev.spa.insight.model.LiveSession;
import dev.spa.insight.model.Metrics;
import dev.spa.insight.tracking.SessionTracker;
import java.time.Instant;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SpaShopListenerTest {
    private static final UUID PLAYER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final Instant TIME = Instant.parse("2026-12-07T00:00:00Z");

    public record Trade(boolean selling, int amount, Instant time) {}

    public static final class ShopEvent extends Event {
        private final Player player;

        ShopEvent(Player player) {
            this.player = player;
        }

        public Player creator() { return player; }
        public Trade shop() { return new Trade(true, 1, TIME); }
        public Player trader() { return player; }
        public Trade trade() { return new Trade(false, 12, TIME); }

        @Override public HandlerList getHandlers() { throw new UnsupportedOperationException(); }
    }

    @Test
    void recordsCommittedCreateAndActualTradeUnitsAndDirection() {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(PLAYER);
        var session = mock(LiveSession.class);
        var tracker = mock(SessionTracker.class);
        when(tracker.session(player)).thenReturn(session);
        var milestones = mock(MilestoneRecorder.class);
        when(tracker.milestones()).thenReturn(milestones);

        var listener = new SpaShopListener(null, tracker, null, Runnable::run);
        var event = new ShopEvent(player);
        listener.created(event);
        listener.traded(event);

        verify(session).increment(Metrics.SHOPS_CREATED);
        verify(session).increment(Metrics.SHOP_TRADES);
        verify(session).add(Metrics.SHOP_ITEMS_TRADED, 12);
        verify(session).addBreakdown(Metrics.ACTION_SHOP_TRADE, "BUYING", 1L);
        verify(milestones).record(eq(PLAYER), eq(Milestones.FIRST_SHOP_CREATE), anyLong(), eq("live"),
                eq("type=SELLING"));
        verify(milestones).record(PLAYER, Milestones.FIRST_SHOP_TRADE, TIME.toEpochMilli(), "live",
                "type=BUYING amount=12");
    }
}
