package dev.spa.insight.source;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.UUID;

/**
 * 所持金と、EssentialsX の userdata に残る情報を読む。APIを経由しないのでバージョン差に強い。
 * 所持金と最後の名前は SpaCoin の plugins/SpaCoin/userdata/&lt;UUID&gt;.yml（同じ形）を先に読み、無ければ
 * 移行前の plugins/Essentials/userdata/&lt;UUID&gt;.yml を読む。ホーム数・ログイン時刻は Essentials の控えがある間だけ取る。
 * 記録の項目名（essentials の money など）は、既存の集計と合わせるため変えない。
 */
public class EssentialsSource implements SourceAdapter {

    private final File userdata;
    private final File spacoin;

    public EssentialsSource(File pluginsFolder) {
        this.userdata = new File(new File(pluginsFolder, "Essentials"), "userdata");
        this.spacoin = new File(new File(pluginsFolder, "SpaCoin"), "userdata");
    }

    @Override
    public String id() {
        return "essentials";
    }

    @Override
    public SourceStatus probe() {
        if (!userdata.isDirectory() && !spacoin.isDirectory()) {
            return SourceStatus.unavailable(id(), "userdata がありません: " + spacoin.getPath() + ", " + userdata.getPath());
        }
        return SourceStatus.available(id(), "spacoin=" + count(spacoin) + "件 essentials=" + count(userdata) + "件");
    }

    private static int count(File dir) {
        String[] files = dir.list();
        return files == null ? 0 : files.length;
    }

    @Override
    public void collect(Sink sink) {
        for (UUID uuid : sink.targets()) {
            File essentialsFile = new File(userdata, uuid + ".yml");
            File spacoinFile = new File(spacoin, uuid + ".yml");
            YamlConfiguration money = spacoinFile.isFile() ? YamlConfiguration.loadConfiguration(spacoinFile) : null;
            YamlConfiguration data = essentialsFile.isFile() ? YamlConfiguration.loadConfiguration(essentialsFile) : null;
            YamlConfiguration wallet = money != null ? money : data;
            if (wallet == null) {
                continue;
            }
            if (wallet.contains("money")) {
                sink.value(uuid, "money", wallet.getString("money", "0"));
            }
            if (wallet.contains("last-account-name")) {
                sink.value(uuid, "last_account_name", wallet.getString("last-account-name", ""));
            }
            if (data == null) {
                continue;
            }
            ConfigurationSection homes = data.getConfigurationSection("homes");
            sink.value(uuid, "homes", homes == null ? 0 : homes.getKeys(false).size());
            if (data.contains("timestamps.logout")) {
                sink.value(uuid, "last_logout", data.getLong("timestamps.logout", 0L));
            }
            if (data.contains("timestamps.login")) {
                sink.value(uuid, "last_login", data.getLong("timestamps.login", 0L));
            }
        }
    }

    /** Essentials の userdata（移行前のプレイヤー一覧・時刻の遡及に使う）。 */
    public File userdataFolder() {
        return userdata;
    }
}
