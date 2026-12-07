package dev.spa.insight.source;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.UUID;

/**
 * EcoLifeAssist の plugins/EcoLifeAssist/homes.yml を読む。形式は players.&lt;UUID&gt;.homes.&lt;名前&gt;。ホーム数を取る。
 */
public class EcoLifeHomesSource implements SourceAdapter {

    private final File homesFile;

    public EcoLifeHomesSource(File pluginsFolder) {
        this.homesFile = new File(new File(pluginsFolder, "EcoLifeAssist"), "homes.yml");
    }

    @Override
    public String id() {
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
