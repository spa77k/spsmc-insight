package dev.spa.insight.export;

import dev.spa.insight.InsightConfig;
import dev.spa.insight.util.TimeUtil;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExportRetentionTest {

    /** 2026-12-19(土) JST。先週は 2026-W50、今週は 2026-W51。 */
    private static final long NOW = LocalDate.of(2026, 12, 19).atStartOfDay(TimeUtil.ZONE).toInstant().toEpochMilli();

    @TempDir
    Path dataFolder;

    private Path root;
    private ExportRetention retention;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createDirectories(dataFolder.resolve("exports"));
        retention = new ExportRetention(dataFolder, "exports", Logger.getAnonymousLogger());
    }

    private ExportRetention with(String directory) {
        return new ExportRetention(dataFolder, directory, Logger.getAnonymousLogger());
    }

    private Path week(String name) throws IOException {
        Path dir = Files.createDirectories(root.resolve(name));
        Files.writeString(dir.resolve("summary.json"), "{}");
        Files.writeString(dir.resolve("sessions.jsonl"), "x".repeat(1000));
        return dir;
    }

    @Test
    void removesOnlyWeeksOlderThanRetention() throws IOException {
        for (String w : List.of("2026-W44", "2026-W46", "2026-W47", "2026-W50", "2026-W51", "2026-W52")) {
            week(w);
        }
        ExportRetention.Result result = retention.prune(4, NOW);
        // 先週 W50 から数えて4週 = W47..W50 を残す。W46 以前を消す。今週以降は残る。
        assertEquals(List.of("2026-W44", "2026-W46"), result.removedWeeks());
        assertEquals(2 * 1002L, result.freedBytes());
        assertFalse(Files.exists(root.resolve("2026-W46")));
        assertTrue(Files.isDirectory(root.resolve("2026-W47")));
        assertTrue(Files.isDirectory(root.resolve("2026-W50")));
        assertTrue(Files.isDirectory(root.resolve("2026-W51")));
        assertTrue(Files.isDirectory(root.resolve("2026-W52")));
    }

    @Test
    void boundaryWeekIsKept() throws IOException {
        week("2026-W47");
        week("2026-W46");
        retention.prune(4, NOW);
        assertTrue(Files.exists(root.resolve("2026-W47")));
        assertFalse(Files.exists(root.resolve("2026-W46")));
    }

    @Test
    void crossesYearBoundary() throws IOException {
        week("2025-W52");
        week("2026-W01");
        // 2026-W02 を先週として4週残すと、W02・W01・2025-W52・2025-W51 が残る。
        long now = LocalDate.of(2026, 1, 14).atStartOfDay(TimeUtil.ZONE).toInstant().toEpochMilli();
        assertEquals("2026-W02", TimeUtil.previousWeekKey(now));
        week("2025-W51");
        week("2025-W50");
        retention.prune(4, now);
        assertFalse(Files.exists(root.resolve("2025-W50")));
        assertTrue(Files.exists(root.resolve("2025-W51")));
        assertTrue(Files.exists(root.resolve("2025-W52")));
        assertTrue(Files.exists(root.resolve("2026-W01")));
    }

    @Test
    void disabledDeletesNothing() throws IOException {
        week("2020-W01");
        assertTrue(retention.prune(0, NOW).removedWeeks().isEmpty());
        assertTrue(retention.prune(-3, NOW).removedWeeks().isEmpty());
        assertTrue(Files.exists(root.resolve("2020-W01")));
    }

    @Test
    void ignoresNamesThatAreNotIsoWeeks() throws IOException {
        for (String name : List.of("2020-W1", "2020-W00", "2020-W54", "2021-W53", "old-2020-W01", "2020-W01-bak",
                "backup", "2020-01-01", "2020_W01")) {
            week(name);
        }
        // 2021 年は 52 週まで。W53 は存在しない週なので触らない。
        Files.writeString(root.resolve("2019-W01"), "file named like a week");
        Files.writeString(root.resolve("notes.txt"), "keep");

        ExportRetention.Result result = retention.prune(4, NOW);

        assertTrue(result.removedWeeks().isEmpty());
        assertTrue(Files.exists(root.resolve("2021-W53")));
        assertTrue(Files.exists(root.resolve("2020-W54")));
        assertTrue(Files.isRegularFile(root.resolve("2019-W01")));
        assertTrue(Files.exists(root.resolve("notes.txt")));
        assertTrue(Files.exists(root.resolve("backup/summary.json")));
    }

    @Test
    void doesNotFollowSymbolicLinks(@TempDir Path outside) throws IOException {
        Path target = Files.createDirectories(outside.resolve("precious"));
        Files.writeString(target.resolve("data.txt"), "keep");
        try {
            Files.createSymbolicLink(root.resolve("2020-W01"), target);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("シンボリックリンクを作れない環境");
        }
        // 週フォルダの中のリンクは、リンク自体だけが消えて先は残る。
        Path inner = week("2020-W02");
        Files.createSymbolicLink(inner.resolve("link"), target);

        ExportRetention.Result result = retention.prune(4, NOW);

        assertEquals(List.of("2020-W02"), result.removedWeeks());
        assertTrue(Files.isSymbolicLink(root.resolve("2020-W01")));
        assertTrue(Files.exists(target.resolve("data.txt")));
        assertFalse(Files.exists(root.resolve("2020-W02")));
    }

    @Test
    void missingRootIsHarmless() {
        ExportRetention missing = with("nope");
        assertTrue(missing.prune(4, NOW).removedWeeks().isEmpty());
    }

    @Test
    void failureOfOneWeekDoesNotStopTheRest() throws IOException {
        Path locked = week("2020-W01");
        week("2020-W02");
        Assumptions.assumeTrue(locked.toFile().setWritable(false) && !Files.isWritable(locked),
                "書き込み禁止にできない環境（root 実行など）");
        try {
            ExportRetention.Result result = retention.prune(4, NOW);
            assertEquals(List.of("2020-W01"), result.failedWeeks());
            assertEquals(List.of("2020-W02"), result.removedWeeks());
        } finally {
            locked.toFile().setWritable(true);
        }
    }

    @Test
    void weekKeyValidationIsStrict() {
        assertTrue(TimeUtil.isValidWeekKey("2026-W01"));
        assertTrue(TimeUtil.isValidWeekKey("2026-W53"));
        assertTrue(TimeUtil.isValidWeekKey("2020-W53"));
        assertTrue(TimeUtil.isValidWeekKey("0001-W01"));
        assertFalse(TimeUtil.isValidWeekKey("2025-W53"));
        assertFalse(TimeUtil.isValidWeekKey("2021-W53"));
        assertFalse(TimeUtil.isValidWeekKey("2026-W00"));
        assertFalse(TimeUtil.isValidWeekKey("2026-W54"));
        assertFalse(TimeUtil.isValidWeekKey("2026-W99"));
        assertFalse(TimeUtil.isValidWeekKey("0000-W01"));
        assertFalse(TimeUtil.isValidWeekKey("2026-W1"));
        assertFalse(TimeUtil.isValidWeekKey("2026-w01"));
        assertFalse(TimeUtil.isValidWeekKey(" 2026-W01"));
        assertFalse(TimeUtil.isValidWeekKey("2026-W01 "));
        assertFalse(TimeUtil.isValidWeekKey("２０２６-W01"));
        assertFalse(TimeUtil.isValidWeekKey(""));
        assertFalse(TimeUtil.isValidWeekKey(null));
    }

    @Test
    void unsafeExportDirectoriesAreSkipped(@TempDir Path elsewhere) throws IOException {
        // データフォルダの外・データフォルダ自身にも、消されうる週フォルダを置いておく。
        Path outside = Files.createDirectories(dataFolder.getParent().resolve(dataFolder.getFileName() + "-outside"));
        try {
            Files.createDirectories(outside.resolve("2020-W01"));
            Files.createDirectories(dataFolder.resolve("2020-W01"));
            Files.createDirectories(elsewhere.resolve("2020-W01"));
            week("2020-W01");
            String outsideRelative = "../" + outside.getFileName();
            List<String> unsafe = new java.util.ArrayList<>(List.of(outsideRelative, "exports/../../" + outside.getFileName(),
                    "exports/..", "..", ".", "./", "", "   ", elsewhere.toString(), elsewhere.toAbsolutePath().toString()));
            unsafe.add(null);
            for (String directory : unsafe) {
                ExportRetention.Result result = with(directory).prune(4, NOW);
                assertTrue(result.removedWeeks().isEmpty(), "skipped: " + directory);
                assertTrue(result.failedWeeks().isEmpty(), "skipped: " + directory);
            }
            assertTrue(Files.isDirectory(outside.resolve("2020-W01")));
            assertTrue(Files.isDirectory(dataFolder.resolve("2020-W01")));
            assertTrue(Files.isDirectory(elsewhere.resolve("2020-W01")));
            assertTrue(Files.isDirectory(root.resolve("2020-W01")));
        } finally {
            Files.deleteIfExists(outside.resolve("2020-W01"));
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void symbolicLinkExportDirectoryIsSkipped(@TempDir Path elsewhere) throws IOException {
        Path target = Files.createDirectories(elsewhere.resolve("2020-W01"));
        Files.writeString(target.resolve("data.txt"), "keep");
        Path insideTarget = Files.createDirectories(dataFolder.resolve("real"));
        Files.createDirectories(insideTarget.resolve("2020-W01"));
        try {
            Files.createSymbolicLink(dataFolder.resolve("linked"), elsewhere);
            Files.createSymbolicLink(dataFolder.resolve("linked-inside"), insideTarget);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("シンボリックリンクを作れない環境");
        }
        assertTrue(with("linked").prune(4, NOW).removedWeeks().isEmpty());
        assertTrue(with("linked-inside").prune(4, NOW).removedWeeks().isEmpty());
        assertTrue(with("linked/sub").prune(4, NOW).removedWeeks().isEmpty());
        assertTrue(Files.exists(target.resolve("data.txt")));
        assertTrue(Files.isDirectory(insideTarget.resolve("2020-W01")));
    }

    @Test
    void nestedRelativeDirectoryWorks() throws IOException {
        Path nested = Files.createDirectories(dataFolder.resolve("out/weekly"));
        Files.createDirectories(nested.resolve("2020-W01"));
        assertEquals(List.of("2020-W01"), with("out/./weekly").prune(4, NOW).removedWeeks());
    }

    @Test
    void keepingOneWeekKeepsLastWeek() throws IOException {
        week("2026-W48");
        week("2026-W49");
        week("2026-W50");
        week("2026-W51");
        ExportRetention.Result result = retention.prune(1, NOW);
        assertEquals(List.of("2026-W48", "2026-W49"), result.removedWeeks());
        assertTrue(Files.isDirectory(root.resolve("2026-W50")));
        assertTrue(Files.isDirectory(root.resolve("2026-W51")));
    }

    @Test
    void hugeRetentionDoesNotOverflow() throws IOException {
        week("0001-W01");
        week("2020-W01");
        for (int keep : new int[]{Integer.MAX_VALUE, Integer.MAX_VALUE - 1, 200_000_000}) {
            ExportRetention.Result result = retention.prune(keep, NOW);
            assertTrue(result.removedWeeks().isEmpty());
            assertTrue(result.failedWeeks().isEmpty());
        }
        assertTrue(retention.prune(1, Long.MAX_VALUE).removedWeeks().isEmpty());
        assertTrue(retention.prune(1, Long.MIN_VALUE).removedWeeks().isEmpty());
        assertTrue(Files.isDirectory(root.resolve("0001-W01")));
        assertTrue(Files.isDirectory(root.resolve("2020-W01")));
    }

    @Test
    void configDefaultsAndClamp() throws Exception {
        assertEquals(26, config("export:\n  retention-weeks: 26\n").exportRetentionWeeks());
        assertEquals(0, config("export:\n  retention-weeks: 0\n").exportRetentionWeeks());
        assertEquals(0, config("export:\n  retention-weeks: -5\n").exportRetentionWeeks());
        assertEquals(1, config("export:\n  retention-weeks: 1\n").exportRetentionWeeks());
        assertEquals(52, config("export:\n  retention-weeks: 52\n").exportRetentionWeeks());
        assertEquals(Integer.MAX_VALUE,
                config("export:\n  retention-weeks: 2147483647\n").exportRetentionWeeks());
    }

    @Test
    void shippedConfigEnablesRetention() throws Exception {
        try (var in = getClass().getResourceAsStream("/config.yml")) {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
            assertEquals(26, new InsightConfig(yaml).exportRetentionWeeks());
        }
    }

    private static InsightConfig config(String text) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return new InsightConfig(yaml);
    }
}
