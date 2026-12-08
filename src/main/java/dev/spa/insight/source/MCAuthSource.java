package dev.spa.insight.source;

import dev.spa.insight.milestone.Milestones;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;

/**
 * MCAuth の mcauth.db を読み取り専用で読む。
 * 連携日時は保存されていないため、マイルストーンは最初の観測時刻を使う。
 */
public class MCAuthSource implements SourceAdapter {

    private final File database;

    public MCAuthSource(File pluginsFolder) {
        this.database = new File(new File(pluginsFolder, "MCAuth"), "mcauth.db");
    }

    @Override
    public String id() {
        return "mcauth";
    }

    @Override
    public SourceStatus probe() {
        if (!database.exists()) {
            return SourceStatus.unavailable(id(), "mcauth.db が見つかりません: " + database.getParent());
        }
        try (Connection connection = SqliteReader.openReadOnly(database);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT uuid, discord_user_id, discord_user_name FROM authenticated_players LIMIT 0");
             ResultSet ignored = statement.executeQuery()) {
            return SourceStatus.available(id(), database.getPath());
        } catch (Exception e) {
            return SourceStatus.error(id(), e);
        }
    }

    @Override
    public void collect(Sink sink) throws Exception {
        try (Connection connection = SqliteReader.openReadOnly(database);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT discord_user_id, discord_user_name FROM authenticated_players WHERE uuid = ?")) {
            for (UUID uuid : sink.targets()) {
                statement.setString(1, uuid.toString());
                try (ResultSet result = statement.executeQuery()) {
                    if (result.next()) {
                        recordLinked(sink, uuid, result.getString("discord_user_id"),
                                result.getString("discord_user_name"));
                    } else {
                        recordUnlinked(sink, uuid);
                    }
                }
            }
        }
    }

    private static void recordLinked(Sink sink, UUID uuid, String discordId, String discordName) {
        sink.value(uuid, "linked", true);
        sink.value(uuid, "discord_user_id", discordId);
        sink.value(uuid, "discord_user_name", discordName);
        sink.milestone(uuid, Milestones.FIRST_DISCORD_LINK, sink.now(), "mcauth");
    }

    private static void recordUnlinked(Sink sink, UUID uuid) {
        sink.value(uuid, "linked", false);
        // 前の取り込みで保存した連携先を残さない。
        sink.value(uuid, "discord_user_id", "");
        sink.value(uuid, "discord_user_name", "");
    }
}
