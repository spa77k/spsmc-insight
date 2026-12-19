package dev.spa.insight.export;

import dev.spa.insight.util.TimeUtil;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.logging.Logger;

/**
 * 保持週数を超えた週次エクスポートのフォルダ（YYYY-Www）を消す。
 * 出力先はデータフォルダ配下の相対パスに限り、外を指す・リンクを含む設定では何も消さない。
 * 出力先の直下にある、通常のフォルダで名前が実在する ISO 週のものだけを対象にし、
 * それ以外（ファイル・シンボリックリンク・名前の違うフォルダ）には触れない。
 * 1つ消せなくても残りの処理を続け、例外は外へ出さない。
 */
public class ExportRetention {

    private final Path dataFolder;
    private final String exportDirectory;
    private final Logger logger;

    public ExportRetention(Path dataFolder, String exportDirectory, Logger logger) {
        this.dataFolder = dataFolder;
        this.exportDirectory = exportDirectory;
        this.logger = logger;
    }

    public record Result(List<String> removedWeeks, long freedBytes, List<String> failedWeeks) {
    }

    /**
     * 先週（最新の出力対象）から数えて keepWeeks 週より古い週のフォルダを消す。
     * keepWeeks が 0 以下なら何もしない。今週以降の週は常に残す。
     */
    public Result prune(int keepWeeks, long nowMillis) {
        List<String> removed = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        long freed = 0L;
        if (keepWeeks <= 0) {
            return new Result(removed, freed, failed);
        }

        LocalDate cutoff;
        try {
            cutoff = TimeUtil.weekStartDate(TimeUtil.previousWeekKey(nowMillis)).minusWeeks(keepWeeks - 1L);
        } catch (RuntimeException e) {
            // 保持週数や時刻が大きすぎて日付にできないときは、消すものはないとみなす。
            return new Result(removed, freed, failed);
        }
        if (cutoff.getYear() < 1) {
            // 西暦1年より前の週は存在しないので、消すものはない。
            return new Result(removed, freed, failed);
        }

        Path rootReal = resolveRoot();
        if (rootReal == null) {
            return new Result(removed, freed, failed);
        }

        List<Path> candidates = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(rootReal)) {
            for (Path entry : entries) {
                if (isExpired(entry, rootReal, cutoff)) {
                    candidates.add(entry);
                }
            }
        } catch (IOException | RuntimeException e) {
            logger.warning("エクスポートの出力先を調べられませんでした: " + e.getMessage());
            return new Result(removed, freed, failed);
        }

        candidates.sort(null);
        for (Path candidate : candidates) {
            String week = candidate.getFileName().toString();
            try {
                freed += deleteTree(candidate);
                removed.add(week);
            } catch (IOException | RuntimeException e) {
                failed.add(week);
                logger.warning("古いエクスポートを削除できませんでした (" + week + "): " + e.getMessage());
            }
        }
        if (!removed.isEmpty()) {
            logger.info("保持週数を超えたエクスポートを削除しました: " + removed + " 約" + freed / 1024 / 1024 + "MB");
        }
        return new Result(removed, freed, failed);
    }

    /**
     * export.directory を、データフォルダの実体配下にある実体パスへ解決する。
     * 安全に扱えない設定なら警告して null、出力先がまだ無いだけなら黙って null を返す。
     */
    Path resolveRoot() {
        if (exportDirectory == null || exportDirectory.isBlank()) {
            return unsafe("空です");
        }
        Path relative;
        try {
            relative = Path.of(exportDirectory);
        } catch (InvalidPathException e) {
            return unsafe("パスとして読めません");
        }
        if (relative.isAbsolute() || relative.getRoot() != null) {
            return unsafe("絶対パスです");
        }
        for (Path part : relative) {
            if (part.toString().equals("..")) {
                return unsafe("「..」を含みます");
            }
        }
        Path normalized = relative.normalize();
        if (normalized.toString().isEmpty() || normalized.toString().equals(".")) {
            return unsafe("データフォルダ自身を指しています");
        }

        try {
            if (!Files.isDirectory(dataFolder)) {
                return null;
            }
            Path dataReal = dataFolder.toRealPath();
            Path current = dataFolder;
            for (Path part : normalized) {
                current = current.resolve(part.toString());
                if (Files.isSymbolicLink(current)) {
                    return unsafe("シンボリックリンクを含みます");
                }
                if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                    return null;
                }
            }
            if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                return null;
            }
            Path rootReal = current.toRealPath();
            if (!rootReal.startsWith(dataReal) || rootReal.equals(dataReal)) {
                return unsafe("データフォルダの外を指しています");
            }
            return rootReal;
        } catch (IOException | RuntimeException e) {
            logger.warning("エクスポートの出力先を確かめられませんでした: " + e.getMessage());
            return null;
        }
    }

    private Path unsafe(String reason) {
        logger.warning("export.directory (" + exportDirectory + ") が" + reason
                + "。安全のため古いエクスポートの削除をスキップしました。");
        return null;
    }

    /** cutoff（残す最も古い週の月曜）より前の、出力先直下に実在する ISO 週の通常フォルダか。 */
    static boolean isExpired(Path entry, Path rootReal, LocalDate cutoff) {
        Path fileName = entry.getFileName();
        if (fileName == null) {
            return false;
        }
        String name = fileName.toString();
        if (!TimeUtil.isValidWeekKey(name)) {
            return false;
        }
        try {
            BasicFileAttributes attributes = Files.readAttributes(entry, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isDirectory() || attributes.isSymbolicLink() || attributes.isOther()) {
                return false;
            }
            Path real = entry.toRealPath();
            if (!real.equals(rootReal.resolve(name)) || !rootReal.equals(real.getParent())) {
                return false;
            }
            return TimeUtil.weekStartDate(name).isBefore(cutoff);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** リンクはたどらず、リンク自体だけを消す。消したファイルの合計バイト数を返す。 */
    private static long deleteTree(Path directory) throws IOException {
        long[] bytes = new long[1];
        Files.walkFileTree(directory, EnumSet.noneOf(FileVisitOption.class), Integer.MAX_VALUE,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes)
                            throws IOException {
                        if (Files.isSymbolicLink(dir)) {
                            Files.delete(dir);
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                        if (attributes.isRegularFile()) {
                            bytes[0] += attributes.size();
                        }
                        Files.delete(file);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
                        if (error != null) {
                            throw error;
                        }
                        Files.delete(dir);
                        return FileVisitResult.CONTINUE;
                    }
                });
        return bytes[0];
    }
}
