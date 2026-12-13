package dev.spa.insight.source;

import dev.spa.insight.milestone.Milestones;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;

/**
 * SpaJob の SQLite を読み、本職・副業と、職業に就いた初回を取り込む。
 * 時刻は今の職業に替えた時刻なので、実際に初めて就いた時刻より遅く出ることがある。
 */
public class SpaJobSource implements SourceAdapter {

    private final File database;

    public SpaJobSource(File pluginsFolder) {
        this.database = SqliteReader.findDatabase(new File(pluginsFolder, "SpaJob"), "spajob.db");
    }

    @Override
    public String id() {
        return "spajob";
    }

    @Override
    public SourceStatus probe() {
        if (database == null) {
            return SourceStatus.unavailable(id(), "SQLiteファイルが見つかりません");
        }
        try (Connection connection = SqliteReader.openReadOnly(database)) {
            if (!SqliteReader.hasTable(connection, "job_slots")) {
                return SourceStatus.unavailable(id(), "job_slots テーブルがありません: " + database.getName());
            }
            return SourceStatus.available(id(), database.getPath());
        } catch (Exception e) {
            return SourceStatus.error(id(), e);
        }
    }

    @Override
    public void collect(Sink sink) throws Exception {
        if (database == null) {
            return;
        }
        try (Connection connection = SqliteReader.openReadOnly(database);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT main, sub, main_changed, sub_changed FROM job_slots WHERE uuid = ?")) {
            for (UUID uuid : sink.targets()) {
                statement.setString(1, uuid.toString());
                try (ResultSet result = statement.executeQuery()) {
                    if (result.next()) {
                        collectOne(sink, uuid, result.getString(1), result.getString(2),
                                result.getLong(3), result.getLong(4));
                    }
                }
            }
        }
    }

    static void collectOne(Sink sink, UUID uuid, String main, String sub, long mainChanged, long subChanged) {
        sink.value(uuid, "job_main", main);
        sink.value(uuid, "job_sub", sub);
        long first = Long.MAX_VALUE;
        if (main != null && mainChanged > 0) {
            first = mainChanged;
        }
        if (sub != null && subChanged > 0) {
            first = Math.min(first, subChanged);
        }
        if (main == null && sub == null) {
            return;
        }
        sink.milestone(uuid, Milestones.FIRST_JOB, first == Long.MAX_VALUE ? sink.now() : first,
                main != null ? main : sub);
    }
}
