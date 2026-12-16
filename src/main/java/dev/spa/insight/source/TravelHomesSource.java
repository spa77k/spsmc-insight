package dev.spa.insight.source;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.UUID;

/**
 * SpaTravel の plugins/SpaTravel/homes.yml を読む。形式は players.&lt;UUID&gt;.homes.&lt;名前&gt;。ホーム数を取る。
 */
public class TravelHomesSource implements SourceAdapter {

    private final File homesFile;

    public TravelHomesSource(File pluginsFolder) {
        this.homesFile = new File(new File(pluginsFolder, "SpaTravel"), "homes.yml");
    }

    @Override
    public String id() {
        // IDは設定の sources と記録のキーに使っているので ecolife のままにする。
        return "ecolife";
    }

    @Override
    public SourceStatus probe() {
        if (!homesFile.isFile()) {
            return SourceStatus.unavailable(id(), "homes.yml が見つかりません: " + homesFile.getPath());
        }
        return SourceStatus.available(id(), homesFile.getPath());
    }

    @Override
    public void collect(Sink sink) {
        if (!homesFile.isFile()) {
            return;
        }
        ConfigurationSection players = YamlConfiguration.loadConfiguration(homesFile).getConfigurationSection("players");
        for (UUID uuid : sink.targets()) {
            ConfigurationSection homes = players == null ? null : players.getConfigurationSection(uuid + ".homes");
            sink.value(uuid, "homes", homes == null ? 0 : homes.getKeys(false).size());
        }
    }
}
