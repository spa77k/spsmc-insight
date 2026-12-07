package dev.spa.insight.source;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.UUID;

/**
 * SpaCoin の plugins/SpaCoin/userdata/&lt;UUID&gt;.yml を読む。所持金（money）と最後の名前（last-account-name）。
 */
public class SpaCoinSource implements SourceAdapter {

    private final File userdata;

    public SpaCoinSource(File pluginsFolder) {
        this.userdata = new File(new File(pluginsFolder, "SpaCoin"), "userdata");
    }

    @Override
    public String id() {
        return "spacoin";
    }

    @Override
    public SourceStatus probe() {
        String[] files = userdata.list();
        if (files == null) {
            return SourceStatus.unavailable(id(), "userdata がありません: " + userdata.getPath());
        }
        return SourceStatus.available(id(), files.length + "件");
    }

    @Override
    public void collect(Sink sink) {
        for (UUID uuid : sink.targets()) {
            File file = new File(userdata, uuid + ".yml");
            if (!file.isFile()) {
                continue;
            }
            YamlConfiguration data = YamlConfiguration.loadConfiguration(file);
            if (data.contains("money")) {
                sink.value(uuid, "money", data.getString("money", "0"));
            }
            if (data.contains("last-account-name")) {
                sink.value(uuid, "last_account_name", data.getString("last-account-name", ""));
            }
        }
    }
}
