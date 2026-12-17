package dev.spa.insight.listener;

import dev.spa.insight.InsightConfig;
import dev.spa.insight.milestone.MilestoneRecorder;
import dev.spa.insight.model.LiveSession;
import dev.spa.insight.model.Metrics;
import dev.spa.insight.tracking.SessionTracker;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 操作イベントのアクティブ時間が active-timeout-seconds で切られることと、tracking.* の個別無効化。
 */
class ListenerTrackingTest {
    private static final UUID PLAYER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final long TIMEOUT_SECONDS = 60L;

    SessionTracker tracker;
    Player player;
    LiveSession session;

    @BeforeEach void setUp() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("active-timeout-seconds", TIMEOUT_SECONDS);
        tracker = new SessionTracker(null, null, null, mock(MilestoneRecorder.class), new InsightConfig(yaml),
                mock(ExecutorService.class), Logger.getAnonymousLogger());
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(PLAYER);
        // 10分前に接続し、その後操作が無かった（AFK）。
        session = new LiveSession(PLAYER, "alice", System.currentTimeMillis() - 600_000L, "2026-12-17", "build");
        tracker.live().put(PLAYER, session);
    }

    private long count(String metric) {
        var value = session.counters().get(metric);
        return value == null ? 0L : value.get();
    }

    private BlockBreakEvent breakEvent() {
        BlockBreakEvent event = mock(BlockBreakEvent.class);
        Block block = mock(Block.class);
        when(block.getType()).thenReturn(Material.STONE);
        when(event.getBlock()).thenReturn(block);
        when(event.getPlayer()).thenReturn(player);
        return event;
    }

    private PlayerInteractEvent interactEvent() {
        PlayerInteractEvent event = mock(PlayerInteractEvent.class);
        when(event.getPlayer()).thenReturn(player);
        return event;
    }

    @Test void afkGapIsNotCountedAsActiveForBlockChatAndInventory() {
        new BlockListener(tracker, true, true).onBreak(breakEvent());
        assertEquals(0L, session.activeMillis(), "AFK後の最初の操作でAFK時間を足さない");

        // 猶予内の操作はアクティブ時間に足す。
        session.touch(System.currentTimeMillis() - 10_000L, Long.MAX_VALUE);
        long before = session.activeMillis();
        new BlockListener(tracker, true, true).onInteract(interactEvent());
        assertTrue(session.activeMillis() - before >= 10_000L);
        assertTrue(session.activeMillis() - before < TIMEOUT_SECONDS * 1000L);

        session.touch(System.currentTimeMillis() - 600_000L, Long.MAX_VALUE);
        before = session.activeMillis();
        PlayerCommandPreprocessEvent command = mock(PlayerCommandPreprocessEvent.class);
        when(command.getPlayer()).thenReturn(player);
        when(command.getMessage()).thenReturn("/home a");
        new ChatListener(tracker, true, true).onCommand(command);
        assertEquals(before, session.activeMillis());

        session.touch(System.currentTimeMillis() - 600_000L, Long.MAX_VALUE);
        InventoryClickEvent click = mock(InventoryClickEvent.class);
        when(click.getWhoClicked()).thenReturn(player);
        new InventoryListener(tracker, true, true).onClick(click);
        assertEquals(before, session.activeMillis());
    }

    @Test void blocksAndInteractionsAreSeparate() {
        new BlockListener(tracker, false, true).onBreak(breakEvent());
        BlockPlaceEvent place = mock(BlockPlaceEvent.class);
        new BlockListener(tracker, false, true).onPlace(place);
        new BlockListener(tracker, false, true).onInteract(interactEvent());
        assertEquals(0L, count(Metrics.BLOCKS_BROKEN));
        assertEquals(1L, count(Metrics.INTERACTIONS));
        verifyNoInteractions(place);

        new BlockListener(tracker, true, false).onInteract(interactEvent());
        new BlockListener(tracker, true, false).onBreak(breakEvent());
        assertEquals(1L, count(Metrics.INTERACTIONS));
        assertEquals(1L, count(Metrics.BLOCKS_BROKEN));
    }

    @Test void chatAndCommandsAreSeparate() {
        AsyncChatEvent chat = mock(AsyncChatEvent.class);
        when(chat.getPlayer()).thenReturn(player);
        when(chat.message()).thenReturn(Component.text("hello"));
        PlayerCommandPreprocessEvent command = mock(PlayerCommandPreprocessEvent.class);
        when(command.getPlayer()).thenReturn(player);
        when(command.getMessage()).thenReturn("/spawn");

        new ChatListener(tracker, false, true).onChat(chat);
        new ChatListener(tracker, false, true).onCommand(command);
        assertEquals(0L, count(Metrics.CHAT_MESSAGES));
        assertEquals(1L, count(Metrics.COMMANDS_USED));

        new ChatListener(tracker, true, false).onChat(chat);
        new ChatListener(tracker, true, false).onCommand(command);
        assertEquals(1L, count(Metrics.CHAT_MESSAGES));
        assertEquals(1L, count(Metrics.COMMANDS_USED));
    }

    @Test void combatAndDeathsAreSeparate() {
        PlayerDeathEvent death = mock(PlayerDeathEvent.class);
        when(death.getEntity()).thenReturn(player);
        EntityDamageByEntityEvent damage = mock(EntityDamageByEntityEvent.class);
        when(damage.getDamager()).thenReturn(player);
        Player victim = mock(Player.class);
        when(victim.getUniqueId()).thenReturn(UUID.fromString("22222222-2222-2222-2222-222222222222"));
        when(damage.getEntity()).thenReturn(victim);
        when(damage.getFinalDamage()).thenReturn(2.0);

        new CombatListener(tracker, false, true).onDeath(death);
        new CombatListener(tracker, false, true).onDamage(damage);
        assertEquals(1L, count(Metrics.DEATHS));
        assertEquals(0L, count(Metrics.DAMAGE_DEALT));

        new CombatListener(tracker, true, false).onDeath(death);
        new CombatListener(tracker, true, false).onDamage(damage);
        assertEquals(1L, count(Metrics.DEATHS));
        assertEquals(200L, count(Metrics.DAMAGE_DEALT));
    }

    @Test void inventoryAndCraftingAreSeparate() {
        InventoryClickEvent click = mock(InventoryClickEvent.class);
        when(click.getWhoClicked()).thenReturn(player);
        CraftItemEvent craft = mock(CraftItemEvent.class, RETURNS_DEEP_STUBS);
        when(craft.getWhoClicked()).thenReturn(player);
        when(craft.getRecipe().getResult().getType()).thenReturn(Material.STICK);

        new InventoryListener(tracker, false, true).onClick(click);
        new InventoryListener(tracker, false, true).onCraft(craft);
        assertEquals(0L, count(Metrics.INVENTORY_CLICKS));
        assertEquals(1L, count(Metrics.ITEMS_CRAFTED));

        new InventoryListener(tracker, true, false).onClick(click);
        new InventoryListener(tracker, true, false).onCraft(craft);
        assertEquals(1L, count(Metrics.INVENTORY_CLICKS));
        assertEquals(1L, count(Metrics.ITEMS_CRAFTED));
    }
}
