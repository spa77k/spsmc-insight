package dev.spa.insight;

import dev.spa.insight.command.InsightCommand;
import dev.spa.insight.export.ExportService;
import dev.spa.insight.listener.BlockListener;
import dev.spa.insight.listener.ChatListener;
import dev.spa.insight.listener.CombatListener;
import dev.spa.insight.listener.InventoryListener;
import dev.spa.insight.listener.MovementListener;
import dev.spa.insight.listener.ProgressionListener;
import dev.spa.insight.listener.SessionListener;
import dev.spa.insight.listener.SpaShopListener;
import dev.spa.insight.milestone.MilestoneRecorder;
import dev.spa.insight.source.SourceRegistry;
import dev.spa.insight.storage.Database;
import dev.spa.insight.storage.PlayerStore;
import dev.spa.insight.storage.RetentionService;
import dev.spa.insight.storage.SessionStore;
import dev.spa.insight.tracking.SessionTracker;
import dev.spa.insight.util.TimeUtil;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public class InsightPlugin extends JavaPlugin {

    private static final String LAST_EXPORT_KEY = "last_exported_week";

    private Database database;
    private ExecutorService writer;
    private SessionTracker tracker;
    private SourceRegistry sources;
    private ExportService exportService;
    private RetentionService retentionService;
    private InsightConfig insightConfig;

    @Override
    public void onEnable() {
        dev.spa.insight.config.ConfigSync.config(this);
        insightConfig = new InsightConfig(getConfig());

        database = new Database(this);
        try {
            database.connect();
        } catch (Exception e) {
            getLogger().severe("データベースを開けませんでした。プラグインを無効化します: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        writer = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "SPSMCInsight-writer");
            thread.setDaemon(true);
            return thread;
        });

        PlayerStore playerStore = new PlayerStore(database);
        SessionStore sessionStore = new SessionStore(database, insightConfig.materialBreakdownTop());
        MilestoneRecorder milestones = new MilestoneRecorder(database, writer, getLogger());
        tracker = new SessionTracker(database, playerStore, sessionStore, milestones, insightConfig, writer,
                getLogger());
        retentionService = new RetentionService(database, getLogger());

        try {
            int orphans = sessionStore.closeOrphans();
            if (orphans > 0) {
                getLogger().info("前回の停止時に開いたままだったセッションを閉じました: " + orphans);
            }
        } catch (Exception e) {
            getLogger().warning("未終了セッションの整理に失敗しました: " + e.getMessage());
        }

        // getDataFolder() は相対パスのことがあり、親をたどると null になる。先に絶対パスへ直す。
        File pluginsFolder = getDataFolder().getAbsoluteFile().getParentFile();
        sources = new SourceRegistry(database, insightConfig, milestones, getLogger());
        sources.discover(pluginsFolder);

        exportService = new ExportService(database, insightConfig, sources, getDataFolder(), getLogger());

        registerListeners();
        if (insightConfig.sourceEnabled("quickshop")) {
            new SpaShopListener(this, tracker, database, writer).start();
        } else {
            writer.execute(() -> database.recordSourceStatus(SpaShopListener.SOURCE, "disabled", "sources.quickshop=false"));
        }
        registerCommand();
        scheduleTasks();

        getLogger().info("SPSMCInsight を有効化しました。連携ソース: " + sources.statuses().size() + "件");
    }

    /**
     * 止める順: 定期処理を止める → 書き込みスレッドの待ち行列の最後でセッションを閉じる → スレッドを止める → DBを閉じる。
     * 閉じる処理を待ち行列に積むので、先に積まれた接続・フラッシュの書き込みと競合しない。
     */
    @Override
    public void onDisable() {
        getServer().getScheduler().cancelTasks(this);
        if (writer != null) {
            if (tracker != null) {
                try {
                    writer.execute(() -> tracker.flushAndCloseAll("server_stop"));
                } catch (RejectedExecutionException e) {
                    tracker.flushAndCloseAll("server_stop");
                }
            }
            writer.shutdown();
            try {
                if (!writer.awaitTermination(15, TimeUnit.SECONDS)) {
                    getLogger().warning("書き込みスレッドの終了を待てませんでした。");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } else if (tracker != null) {
            tracker.flushAndCloseAll("server_stop");
        }
        if (database != null) {
            database.close();
        }
    }

    /**
     * リスナーは1つずつ登録する。イベントAPIの差でどれかが失敗しても、残りは動かす。
     */
    private void registerListeners() {
        register("session", () -> new SessionListener(tracker));
        if (insightConfig.tracking("blocks") || insightConfig.tracking("interactions")) {
            register("block", () -> new BlockListener(tracker, insightConfig.tracking("blocks"),
                    insightConfig.tracking("interactions")));
        }
        if (insightConfig.tracking("combat") || insightConfig.tracking("deaths")) {
            register("combat", () -> new CombatListener(tracker, insightConfig.tracking("combat"),
                    insightConfig.tracking("deaths")));
        }
        if (insightConfig.tracking("chat") || insightConfig.tracking("commands")) {
            register("chat", () -> new ChatListener(tracker, insightConfig.tracking("chat"),
                    insightConfig.tracking("commands")));
        }
        if (insightConfig.tracking("inventory") || insightConfig.tracking("crafting")) {
            register("inventory", () -> new InventoryListener(tracker, insightConfig.tracking("inventory"),
                    insightConfig.tracking("crafting")));
        }
        if (insightConfig.tracking("movement")) {
            register("movement", () -> new MovementListener(tracker, insightConfig.activeTimeoutMillis()));
        }
        if (insightConfig.tracking("advancements")) {
            register("progression", () -> new ProgressionListener(tracker));
        }
    }

    private void register(String name, Supplier<Listener> factory) {
        try {
            getServer().getPluginManager().registerEvents(factory.get(), this);
        } catch (RuntimeException | LinkageError e) {
            getLogger().warning("リスナーを登録できませんでした (" + name + "): " + e
                    + " この分類のデータは欠測になります。");
        }
    }

    private void registerCommand() {
        InsightCommand executor = new InsightCommand(this, database, insightConfig, tracker, sources,
                exportService, retentionService, writer);
        var command = getCommand("insight");
        if (command == null) {
            getLogger().warning("insight コマンドを登録できませんでした。");
            return;
        }
        command.setExecutor(executor);
        command.setTabCompleter(executor);
    }

    private void scheduleTasks() {
        long flushTicks = insightConfig.flushIntervalTicks();
        getServer().getScheduler().runTaskTimerAsynchronously(this, () -> tracker.flushAll(), flushTicks, flushTicks);

        // 外部プラグインの現在値は5分ごとに取り込む。相手に負荷をかけないための間隔。
        getServer().getScheduler().runTaskTimer(this, this::snapshotSources, 20L * 60L, 20L * 300L);

        if (insightConfig.exportEnabled()) {
            getServer().getScheduler().runTaskTimerAsynchronously(this, this::maybeExport, 20L * 120L, 20L * 300L);
        }

        if (insightConfig.exportRetentionWeeks() > 0) {
            getServer().getScheduler().runTaskTimerAsynchronously(this, () -> writer.execute(exportService::pruneOldExports),
                    20L * 660L, 20L * 60L * 60L * 24L);
        }

        if (insightConfig.retentionEnabled()) {
            getServer().getScheduler().runTaskTimerAsynchronously(this, () -> writer.execute(() -> {
                try {
                    retentionService.compress(insightConfig.retentionDetailDays());
                } catch (Exception e) {
                    getLogger().warning("保持期間の圧縮に失敗しました: " + e.getMessage());
                }
            }), 20L * 600L, 20L * 60L * 60L * 24L);
        }
    }

    private void snapshotSources() {
        List<UUID> targets = new ArrayList<>();
        for (Player player : getServer().getOnlinePlayers()) {
            targets.add(player.getUniqueId());
        }
        if (targets.isEmpty()) {
            return;
        }
        // メインスレッド限定の相手は、ここで不変の写しを作ってから書き込みスレッドへ渡す。
        sources.captureMainThread(targets);
        writer.execute(() -> sources.collectAll(targets));
    }

    /**
     * 先週分が未出力で、かつ設定した時刻を過ぎていれば書き出す。
     */
    private void maybeExport() {
        long now = System.currentTimeMillis();
        String target = TimeUtil.previousWeekKey(now);
        ZonedDateTime boundary = TimeUtil.at(TimeUtil.weekEndMillis(target))
                .withHour(insightConfig.exportHour())
                .withMinute(insightConfig.exportMinute());
        if (now < boundary.toInstant().toEpochMilli()) {
            return;
        }
        // 実行済みかどうかの判定もDBを読むため、書き込みスレッド上で行う。出力するときだけ先にフラッシュする。
        writer.execute(() -> {
            if (target.equals(database.getMeta(LAST_EXPORT_KEY, ""))) {
                return;
            }
            tracker.flushAllNow();
            try {
                exportService.export(target);
                database.setMeta(LAST_EXPORT_KEY, target);
            } catch (Exception e) {
                getLogger().warning("週次エクスポートに失敗しました (" + target + "): " + e.getMessage());
                return;
            }
            exportService.pruneOldExports();
        });
    }
}
