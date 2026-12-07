package dev.spa.insight.listener;

import dev.spa.insight.milestone.Milestones;
import dev.spa.insight.model.Metrics;
import dev.spa.insight.source.Reflect;
import dev.spa.insight.storage.Database;
import dev.spa.insight.tracking.SessionTracker;
import java.time.Instant;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** SpaShop の店の作成と成約を記録する。SpaShop は任意の連携先。 */
public final class SpaShopListener implements Listener {

    public static final String SOURCE = "quickshop_events";
    private static final String CREATE_EVENT = "dev.spa.spashop.api.ShopCreateEvent";
    private static final String TRADE_EVENT = "dev.spa.spashop.api.ShopTradeEvent";

    private final JavaPlugin plugin;
    private final SessionTracker tracker;
    private final Database database;
    private final Executor writer;

    public SpaShopListener(JavaPlugin plugin, SessionTracker tracker, Database database, Executor writer) {
        this.plugin = plugin;
        this.tracker = tracker;
        this.database = database;
        this.writer = writer;
    }

    public void start() {
        Plugin spaShop = plugin.getServer().getPluginManager().getPlugin("SpaShop");
        if (spaShop == null || !spaShop.isEnabled()) {
            status("missing", "SpaShop が有効になっていません");
            return;
        }
        try {
            bind(spaShop, CREATE_EVENT, this::created);
            bind(spaShop, TRADE_EVENT, this::traded);
            status("available", "SpaShop " + spaShop.getDescription().getVersion());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            HandlerList.unregisterAll(this);
            status("error", e.toString());
        }
    }

    private void status(String status, String detail) {
        writer.execute(() -> database.recordSourceStatus(SOURCE, status, detail));
        plugin.getLogger().info("SpaShop のイベント連携 " + status + " / " + detail);
    }

    private void bind(Plugin owner, String name, Consumer<Event> handler) throws ClassNotFoundException {
        Class<? extends Event> type = Class.forName(name, true, owner.getClass().getClassLoader()).asSubclass(Event.class);
        plugin.getServer().getPluginManager().registerEvent(type, this, EventPriority.MONITOR, (listener, event) -> {
            if (!type.isInstance(event)) {
                return;
            }
            try {
                handler.accept(event);
            } catch (RuntimeException | LinkageError e) {
                plugin.getLogger().warning("SpaShop の記録に失敗しました: " + e);
            }
        }, plugin, false);
    }

    void created(Event event) {
        if (!(Reflect.call(event, "creator") instanceof Player creator)) {
            return;
        }
        var session = tracker.session(creator);
        if (session != null) {
            session.increment(Metrics.SHOPS_CREATED);
        }
        tracker.milestones().record(creator.getUniqueId(), Milestones.FIRST_SHOP_CREATE,
                System.currentTimeMillis(), "live", "type=" + shopType(Reflect.call(event, "shop")));
    }

    void traded(Event event) {
        if (!(Reflect.call(event, "trader") instanceof Player trader)) {
            return;
        }
        Object trade = Reflect.call(event, "trade");
        int amount = Reflect.asInt(Reflect.call(trade, "amount"), 0);
        if (amount <= 0 || !(Reflect.call(trade, "time") instanceof Instant time)) {
            return;
        }
        String type = shopType(trade);
        var session = tracker.session(trader);
        if (session != null) {
            session.increment(Metrics.SHOP_TRADES);
            session.add(Metrics.SHOP_ITEMS_TRADED, amount);
            session.addBreakdown(Metrics.ACTION_SHOP_TRADE, type, 1L);
        }
        tracker.milestones().record(trader.getUniqueId(), Milestones.FIRST_SHOP_TRADE, time.toEpochMilli(),
                "live", "type=" + type + " amount=" + amount);
    }

    private static String shopType(Object shopOrTrade) {
        return Reflect.call(shopOrTrade, "selling") instanceof Boolean selling
                ? (selling ? "SELLING" : "BUYING") : "UNKNOWN";
    }
}
