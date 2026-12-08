package dev.spa.insight.source;

import dev.spa.insight.milestone.Milestones;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
     */
    public static class SpaGuard implements SourceAdapter {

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
        public void collect(Sink sink) {
            Object api = api();
            if (api == null) {
                return;
            }
            for (UUID uuid : sink.targets()) {
                long area = Reflect.asLong(Reflect.call(api, "totalArea", uuid), -1);
                if (area >= 0) {
                    sink.value(uuid, "land_area", area);
                }
                Object claims = Reflect.call(api, "landsOf", uuid);
                if (claims instanceof Collection<?> list) {
                    sink.value(uuid, "claims", list.size());
                    if (!list.isEmpty()) {
                        sink.milestone(uuid, Milestones.FIRST_CLAIM, sink.now(), "claims=" + list.size());
                    }
                }
            }
        }
    }

    /**
     * SpaShop の出店数と、初めて店を出した時点。
     */
    public static class SpaShop implements SourceAdapter {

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

        void capture() {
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
     * Bolt のコンテナ保護数。チェストを守り始めたかどうかを見る。
     */
    public static class Bolt implements SourceAdapter {

        @Override
        public String id() {
            return "bolt";
        }

        @Override
        public SourceStatus probe() {
            Plugin found = plugin("Bolt");
            if (found == null) {
                return SourceStatus.unavailable(id(), "Bolt が読み込まれていません");
            }
            if (store() == null) {
                return SourceStatus.unavailable(id(), "Bolt の Store を取得できません");
            }
            return SourceStatus.available(id(), "version=" + version(found));
        }

        private Object store() {
            Plugin found = plugin("Bolt");
            Object bolt = Reflect.call(found, "getBolt");
            return bolt == null ? null : Reflect.call(bolt, "getStore");
        }

        @Override
        public void collect(Sink sink) {
            Object store = store();
            if (store == null) {
                return;
            }
            Object future = Reflect.call(store, "loadProtections");
            Object protections = future == null ? null : Reflect.call(future, "join");
            if (!(protections instanceof Collection<?> list)) {
                return;
            }
            Map<UUID, Integer> owned = new HashMap<>();
            for (Object protection : list) {
                Object owner = Reflect.call(protection, "getOwner");
                if (owner instanceof UUID uuid) {
                    owned.merge(uuid, 1, Integer::sum);
                }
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
     * DiscordSRV の連携済みDiscord ID。MCAuth とは別経路の紐付けを拾う。
     */
    public static class DiscordSrv implements SourceAdapter {

        @Override
        public String id() {
            return "discordsrv";
        }

        @Override
        public SourceStatus probe() {
            Plugin found = plugin("DiscordSRV");
            if (found == null) {
                return SourceStatus.unavailable(id(), "DiscordSRV が読み込まれていません");
            }
            if (linkManager() == null) {
                return SourceStatus.unavailable(id(), "AccountLinkManager を取得できません");
            }
            return SourceStatus.available(id(), "version=" + version(found));
        }

        private Object linkManager() {
            Class<?> type = Reflect.type("github.scarsz.discordsrv.DiscordSRV");
            Object instance = Reflect.callStatic(type, "getPlugin");
            return instance == null ? null : Reflect.call(instance, "getAccountLinkManager");
        }

        @Override
        public void collect(Sink sink) {
            Object manager = linkManager();
            if (manager == null) {
                return;
            }
            for (UUID uuid : sink.targets()) {
                String discordId = Reflect.asString(Reflect.call(manager, "getDiscordId", uuid));
                sink.value(uuid, "discord_id", discordId == null ? "" : discordId);
                if (discordId != null && !discordId.isBlank()) {
                    sink.milestone(uuid, Milestones.FIRST_DISCORD_LINK, sink.now(), "discordsrv");
                }
            }
        }
    }

    /**
     * Multiverse のワールド構成。プレイヤーごとの現在地と、サーバーのワールド一覧を残す。
     */
    public static class Multiverse implements SourceAdapter {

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
        public void collect(Sink sink) {
            for (UUID uuid : sink.targets()) {
                org.bukkit.entity.Player player = Bukkit.getPlayer(uuid);
                if (player == null) {
                    continue;
                }
                sink.value(uuid, "current_world", player.getWorld().getName());
                sink.value(uuid, "current_environment", player.getWorld().getEnvironment().name());
            }
        }
    }
}
