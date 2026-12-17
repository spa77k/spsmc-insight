package dev.spa.insight.source;

import dev.spa.insight.milestone.Milestones;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * 各プラグインのAPIをリフレクションで叩く連携。
 * コンパイル時依存を持たないので、相手が更新されても起動は止まらず、その項目だけ欠測になる。
 */
public final class PluginApiSources {

    private PluginApiSources() {
    }

    private static Plugin plugin(String name) {
        Plugin found = Bukkit.getPluginManager().getPlugin(name);
        return found != null && found.isEnabled() ? found : null;
    }

    /**
     * バージョンの取り方はPaperの版で変わるため、取れた方を使う。
     */
    private static String version(Plugin plugin) {
        Object meta = Reflect.call(plugin, "getPluginMeta");
        String version = meta == null ? null : Reflect.asString(Reflect.call(meta, "getVersion"));
        if (version != null) {
            return version;
        }
        Object description = Reflect.call(plugin, "getDescription");
        version = description == null ? null : Reflect.asString(Reflect.call(description, "getVersion"));
        return version == null ? "unknown" : version;
    }

    /**
     * SpaGuard の土地保護。初めて自分の土地を持った時点は定着の分かれ目になりやすい。
     * LandRegistry はメインスレッド限定のため、値はメインスレッドで写してから書き込み側へ渡す。
     */
    public static class SpaGuard implements SourceAdapter, MainThreadCapture {

        record Land(long area, int claims) {
        }

        private volatile Map<UUID, Land> snapshot;

        @Override
        public String id() {
            return "spaguard";
        }

        @Override
        public SourceStatus probe() {
            Plugin found = plugin("SpaGuard");
            if (found == null) {
                return SourceStatus.unavailable(id(), "SpaGuard が読み込まれていません");
            }
            if (api() == null) {
                return SourceStatus.unavailable(id(), "LandApi を取得できません");
            }
            return SourceStatus.available(id(), "version=" + version(found));
        }

        private Object api() {
            Class<?> type = Reflect.type("dev.spa.guard.api.LandApi");
            if (type == null) {
                return null;
            }
            RegisteredServiceProvider<?> registration = Bukkit.getServicesManager().getRegistration(type);
            return registration == null ? null : registration.getProvider();
        }

        @Override
        public void capture(Collection<UUID> targets) {
            capture(api(), targets);
        }

        void capture(Object api, Collection<UUID> targets) {
            snapshot = null;
            if (api == null) {
                return;
            }
            Map<UUID, Land> lands = new HashMap<>();
            for (UUID uuid : targets) {
                long area = Reflect.asLong(Reflect.call(api, "totalArea", uuid), -1);
                int claims = Reflect.call(api, "landsOf", uuid) instanceof Collection<?> list ? list.size() : -1;
                lands.put(uuid, new Land(area, claims));
            }
            snapshot = Map.copyOf(lands);
        }

        @Override
        public void collect(Sink sink) {
            Map<UUID, Land> lands = snapshot;
            if (lands == null) {
                return;
            }
            for (UUID uuid : sink.targets()) {
                Land land = lands.get(uuid);
                if (land == null) {
                    continue;
                }
                if (land.area() >= 0) {
                    sink.value(uuid, "land_area", land.area());
                }
                if (land.claims() >= 0) {
                    sink.value(uuid, "claims", land.claims());
                    if (land.claims() > 0) {
                        sink.milestone(uuid, Milestones.FIRST_CLAIM, sink.now(), "claims=" + land.claims());
                    }
                }
            }
        }
    }

    /**
     * SpaShop の出店数と、初めて店を出した時点。
     */
    public static class SpaShop implements SourceAdapter, MainThreadCapture {

        private volatile Map<UUID, Integer> ownedSnapshot;

        @Override
        public String id() {
            return "quickshop";
        }

        @Override
        public SourceStatus probe() {
            Plugin found = plugin("SpaShop");
            if (found == null) {
                return SourceStatus.unavailable(id(), "SpaShop が有効になっていません");
            }
            if (service() == null) {
                return SourceStatus.unavailable(id(), "SpaShop のサービスを取得できません");
            }
            return SourceStatus.available(id(), "version=" + version(found));
        }

        private Object service() {
            Class<?> api = Reflect.type("dev.spa.spashop.api.SpaShopApi");
            return api == null ? null : Bukkit.getServicesManager().load(api);
        }

        @Override
        public void capture(Collection<UUID> targets) {
            // SpaShop の店舗一覧はメインスレッドから読む。書き込み側へは件数だけを渡す。
            ownedSnapshot = null;
            if (!(Reflect.call(service(), "shops") instanceof Collection<?> list)) {
                return;
            }
            Map<UUID, Integer> owned = new HashMap<>();
            for (Object shop : list) {
                if (Reflect.call(shop, "owner") instanceof UUID owner) {
                    owned.merge(owner, 1, Integer::sum);
                }
            }
            ownedSnapshot = Map.copyOf(owned);
        }

        @Override
        public void collect(Sink sink) {
            Map<UUID, Integer> owned = ownedSnapshot;
            if (owned == null) {
                return;
            }
            for (UUID uuid : sink.targets()) {
                int count = owned.getOrDefault(uuid, 0);
                sink.value(uuid, "shops", count);
                if (count > 0) {
                    sink.milestone(uuid, Milestones.FIRST_SHOP_CREATE, sink.now(), "shops=" + count);
                }
            }
        }
    }

    /**
     * SpaLock のチェストのロック数（ラージチェストは2つ）。チェストを守り始めたかどうかを見る。設定キーは前の Bolt のものを引き継ぐ。
     * ownerCounts はメインスレッドで更新される HashMap のため、メインスレッドで写してから書き込み側へ渡す。
     */
    public static class SpaLock implements SourceAdapter, MainThreadCapture {

        private volatile Map<UUID, Integer> snapshot;

        @Override
        public String id() {
            return "bolt";
        }

        @Override
        public SourceStatus probe() {
            Plugin found = plugin("SpaLock");
            if (found == null) {
                return SourceStatus.unavailable(id(), "SpaLock が読み込まれていません");
            }
            if (counts() == null) {
                return SourceStatus.unavailable(id(), "SpaLock のロック数を取得できません");
            }
            return SourceStatus.available(id(), "version=" + version(found));
        }

        private Map<?, ?> counts() {
            Plugin found = plugin("SpaLock");
            return found != null && Reflect.call(found, "ownerCounts") instanceof Map<?, ?> map ? map : null;
        }

        @Override
        public void capture(Collection<UUID> targets) {
            capture(counts());
        }

        void capture(Map<?, ?> counts) {
            snapshot = null;
            if (counts == null) {
                return;
            }
            Map<UUID, Integer> copy = new HashMap<>();
            for (Map.Entry<?, ?> entry : counts.entrySet()) {
                if (entry.getKey() instanceof UUID owner && entry.getValue() instanceof Integer value) {
                    copy.put(owner, value);
                }
            }
            snapshot = Map.copyOf(copy);
        }

        @Override
        public void collect(Sink sink) {
            Map<UUID, Integer> owned = snapshot;
            if (owned == null) {
                return;
            }
            for (UUID uuid : sink.targets()) {
                int count = owned.getOrDefault(uuid, 0);
                sink.value(uuid, "protections", count);
                if (count > 0) {
                    sink.milestone(uuid, Milestones.FIRST_LOCK, sink.now(), "protections=" + count);
                }
            }
        }
    }

    /**
     * Multiverse のワールド構成。プレイヤーごとの現在地と、サーバーのワールド一覧を残す。
     * プレイヤーの現在地はメインスレッドで写してから書き込み側へ渡す。
     */
    public static class Multiverse implements SourceAdapter, MainThreadCapture {

        record Place(String world, String environment) {
        }

        private volatile Map<UUID, Place> snapshot;

        @Override
        public String id() {
            return "multiverse";
        }

        @Override
        public SourceStatus probe() {
            Plugin found = plugin("Multiverse-Core");
            List<String> worlds = Bukkit.getWorlds().stream().map(org.bukkit.World::getName).toList();
            if (found == null) {
                return SourceStatus.available(id(), "Multiverse-Core なし。Bukkitのワールド一覧を使用: " + worlds);
            }
            return SourceStatus.available(id(), "version=" + version(found) + " worlds=" + worlds);
        }

        @Override
        public void capture(Collection<UUID> targets) {
            capture(targets, Bukkit::getPlayer);
        }

        void capture(Collection<UUID> targets, Function<UUID, Player> players) {
            snapshot = null;
            Map<UUID, Place> places = new HashMap<>();
            for (UUID uuid : targets) {
                Player player = players.apply(uuid);
                if (player == null) {
                    continue;
                }
                World world = player.getWorld();
                places.put(uuid, new Place(world.getName(), world.getEnvironment().name()));
            }
            snapshot = Map.copyOf(places);
        }

        @Override
        public void collect(Sink sink) {
            Map<UUID, Place> places = snapshot;
            if (places == null) {
                return;
            }
            for (UUID uuid : sink.targets()) {
                Place place = places.get(uuid);
                if (place == null) {
                    continue;
                }
                sink.value(uuid, "current_world", place.world());
                sink.value(uuid, "current_environment", place.environment());
            }
        }
    }
}
