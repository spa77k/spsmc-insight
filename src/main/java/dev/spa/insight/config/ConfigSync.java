package dev.spa.insight.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 設定ファイルを JAR 同梱の既定に合わせる。既定にあって手元に無い項目はコメントごと足し、既定に無い項目は消す。
 * 値は変えない。項目を人が自由に増やす節（例: {@code arenas}、{@code games.*.maps}）は free に渡すと、その中には手を出さない
 * （節そのものが無いときだけ既定の中身ごと足す。既定に無い free の節も消さない）。free の {@code *} は1段分の任意のキー。
 * 足すもの・消すものが無ければファイルに触らない。変えたときは前の内容を {@code <名前>.bak} に残し、消した項目と値をログに出す。
 */
public final class ConfigSync {

    /** キーに '.' が入っていても1段として扱うため、パスの区切りに使わない文字を使う。 */
    private static final char SEP = '\u001F';

    private ConfigSync() {
    }

    public record Result(List<String> added, Map<String, Object> removed, List<String> conflicts) {
        public boolean changed() {
            return !added.isEmpty() || !removed.isEmpty();
        }
    }

    /** saveDefaultConfig のあとに config.yml を合わせ、読み直す。 */
    public static Result config(JavaPlugin plugin, String... free) {
        plugin.saveDefaultConfig();
        Result result = file(plugin, "config.yml", free);
        plugin.reloadConfig();
        return result;
    }

    /** データフォルダの resource（JAR 内と同じ相対パス）を合わせる。無ければ既定を書き出すだけ。 */
    public static Result file(JavaPlugin plugin, String resource, String... free) {
        File target = new File(plugin.getDataFolder(), resource);
        Result none = new Result(List.of(), Map.of(), List.of());
        try (InputStream in = plugin.getResource(resource.replace(File.separatorChar, '/'))) {
            if (in == null) {
                return none;
            }
            if (!target.isFile()) {
                plugin.saveResource(resource, false);
                return none;
            }
            String defaultsText = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            String currentText = Files.readString(target.toPath(), StandardCharsets.UTF_8);
            Synced synced = syncText(currentText, defaultsText, free);
            Result result = synced.result();
            for (String conflict : result.conflicts()) {
                plugin.getLogger().warning(resource + ": 既定と形が違うため触りませんでした: " + show(conflict));
            }
            if (result.changed()) {
                Files.copy(target.toPath(), new File(target.getPath() + ".bak").toPath(), StandardCopyOption.REPLACE_EXISTING);
                writeAtomically(target.toPath(), synced.text());
                if (!synced.preserved()) {
                    plugin.getLogger().info(resource + ": 元の書き方のままでは直せなかったため、書き出し直しました（前の内容は .bak）");
                }
                for (String path : result.added()) {
                    plugin.getLogger().info(resource + ": 項目を足しました: " + show(path));
                }
                result.removed().forEach((path, value) ->
                        plugin.getLogger().info(resource + ": 使わない項目を消しました: " + show(path) + " = " + value));
            }
            return result;
        } catch (IOException | InvalidConfigurationException | RuntimeException e) {
            plugin.getLogger().warning(resource + " を既定に合わせられませんでした（そのまま使います）: " + e);
            return none;
        }
    }

    /**
     * 同じフォルダの一時ファイルに書いてから置き換える。書き込み途中で落ちても、元のファイルが半端な中身にならない。
     * ファイルシステムが原子的な移動に対応しないときは、通常の置き換えに切り替える。
     */
    static void writeAtomically(Path target, String text) throws IOException {
        Path directory = target.toAbsolutePath().getParent();
        Path temp = Files.createTempFile(directory, target.getFileName().toString(), ".tmp");
        try {
            Files.writeString(temp, text, StandardCharsets.UTF_8);
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** 合わせた結果。text は変えたときだけ入る。 */
    public record Synced(Result result, String text, boolean preserved) {
    }

    /**
     * 文字列のまま合わせる。元の書き方とコメントを残して行を差し込み・取り除き、読み直して中身が合っていればそれを返す。
     * 合わなければ（行のままでは直せない書き方だったとき）、Paper の書き出しに切り替える。
     */
    public static Synced syncText(String currentText, String defaultsText, String... free)
            throws IOException, InvalidConfigurationException {
        YamlConfiguration current = load(new StringReader(currentText));
        YamlConfiguration defaults = load(new StringReader(defaultsText));
        Result result = sync(current, defaults, free);
        if (!result.changed()) {
            return new Synced(result, null, true);
        }
        String edited = null;
        try {
            edited = edit(currentText, defaultsText, result);
        } catch (RuntimeException ignored) {
            // 行のままで直せなかった。下で書き出しに切り替える。
        }
        if (edited != null) {
            try {
                if (same(load(new StringReader(edited)), current)) {
                    return new Synced(result, edited, true);
                }
            } catch (InvalidConfigurationException ignored) {
                // 壊れた。書き出しに切り替える。
            }
        }
        return new Synced(result, current.saveToString(), false);
    }

    private static String edit(String currentText, String defaultsText, Result result)
            throws IOException, InvalidConfigurationException {
        YamlText cur = new YamlText(currentText, SEP);
        List<YamlText.Block> drop = new ArrayList<>();
        for (String path : result.removed().keySet()) {
            YamlText.Block b = cur.blocks.get(path);
            if (b == null) {
                return null;
            }
            drop.add(b);
        }
        drop.sort((x, y) -> Integer.compare(y.commentStart(), x.commentStart()));
        for (YamlText.Block b : drop) {
            for (int i = b.end(); i >= b.commentStart(); i--) {
                cur.lines.remove(i);
            }
        }
        String text = cur.text();
        YamlConfiguration before = load(new StringReader(text));
        YamlText def = new YamlText(defaultsText, SEP);
        // 足すのは、手元に無いいちばん上の節ごと（既定の書き方とコメントをそのまま写す）。
        List<String> tops = new ArrayList<>();
        for (String path : result.added()) {
            String[] parts = path.split(java.util.regex.Pattern.quote(String.valueOf(SEP)), -1);
            for (int n = 1; n <= parts.length; n++) {
                String prefix = String.join(String.valueOf(SEP), Arrays.copyOf(parts, n));
                if (!before.contains(prefix, true)) {
                    if (!tops.contains(prefix)) {
                        tops.add(prefix);
                    }
                    break;
                }
            }
        }
        for (String top : tops) {
            cur = new YamlText(text, SEP);
            YamlText.Block d = def.blocks.get(top);
            if (d == null) {
                return null;
            }
            int cut = top.lastIndexOf(SEP);
            String parent = cut < 0 ? "" : top.substring(0, cut);
            List<YamlText.Block> siblings = new ArrayList<>();
            for (YamlText.Block b : def.blocks.values()) {
                int c = b.path().lastIndexOf(SEP);
                if ((c < 0 ? "" : b.path().substring(0, c)).equals(parent)) {
                    siblings.add(b);
                }
            }
            siblings.sort((x, y) -> Integer.compare(x.line(), y.line()));
            int at = -1;
            int indent = -1;
            int pos = siblings.indexOf(d);
            for (int k = pos - 1; k >= 0 && at < 0; k--) {
                YamlText.Block s = cur.blocks.get(siblings.get(k).path());
                if (s != null) {
                    at = s.end() + 1;
                    indent = s.indent();
                }
            }
            for (int k = pos + 1; k < siblings.size() && at < 0; k++) {
                YamlText.Block s = cur.blocks.get(siblings.get(k).path());
                if (s != null) {
                    at = s.commentStart();
                    indent = s.indent();
                }
            }
            if (at < 0) {
                if (parent.isEmpty()) {
                    at = cur.lines.size();
                    while (at > 0 && cur.lines.get(at - 1).trim().isEmpty()) {
                        at--;
                    }
                    indent = 0;
                } else {
                    YamlText.Block p = cur.blocks.get(parent);
                    YamlText.Block dp = def.blocks.get(parent);
                    if (p == null || dp == null) {
                        return null;
                    }
                    at = p.end() + 1;
                    indent = p.indent() + (d.indent() - dp.indent());
                }
            }
            List<String> insert = def.extract(d, indent);
            if (indent == 0 && at > 0 && !cur.lines.get(at - 1).trim().isEmpty()) {
                insert.add(0, "");
            }
            cur.lines.addAll(at, insert);
            text = cur.text();
        }
        return text;
    }

    /** 2つの設定の中身（キーと値）が同じか。コメントと書き方は比べない。 */
    static boolean same(YamlConfiguration a, YamlConfiguration b) {
        if (!a.getKeys(true).equals(b.getKeys(true))) {
            return false;
        }
        for (String key : a.getKeys(true)) {
            Object x = a.get(key);
            Object y = b.get(key);
            boolean xs = x instanceof ConfigurationSection;
            boolean ys = y instanceof ConfigurationSection;
            if (xs || ys) {
                if (xs != ys) {
                    return false;
                }
                continue;
            }
            if (!java.util.Objects.equals(x, y)) {
                return false;
            }
        }
        return true;
    }

    static YamlConfiguration load(Reader reader) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().pathSeparator(SEP).parseComments(true);
        try (Reader r = reader) {
            StringBuilder text = new StringBuilder();
            char[] buf = new char[8192];
            for (int n; (n = r.read(buf)) > 0; ) {
                text.append(buf, 0, n);
            }
            yaml.loadFromString(text.toString());
        }
        return yaml;
    }

    /** current を defaults に合わせる（current を書き換える）。 */
    public static Result sync(YamlConfiguration current, YamlConfiguration defaults, String... free) {
        List<String[]> patterns = Arrays.stream(free).map(p -> p.split("\\.")).toList();
        List<String> added = new ArrayList<>();
        Map<String, Object> removed = new LinkedHashMap<>();
        List<String> conflicts = new ArrayList<>();
        char sep = current.options().pathSeparator();

        // 消す。親から順に並ぶので、消した節の子は飛ばす。
        String removedPrefix = null;
        for (String path : new ArrayList<>(current.getKeys(true))) {
            if (removedPrefix != null && path.startsWith(removedPrefix)) {
                continue;
            }
            if (underFree(path, sep, patterns, true)) {
                // free の節は、既定に無くても節ごと残す。
                continue;
            }
            if (!defaults.contains(path, true)) {
                removed.put(path, current.get(path) instanceof ConfigurationSection s ? s.getValues(true) : current.get(path));
                current.set(path, null);
                removedPrefix = path + sep;
            } else if (defaults.isConfigurationSection(path) != current.isConfigurationSection(path)) {
                conflicts.add(path);
                removedPrefix = path + sep;
            }
        }

        // 足す。
        String skipPrefix = null;
        for (String path : defaults.getKeys(true)) {
            if (skipPrefix != null && path.startsWith(skipPrefix)) {
                continue;
            }
            if (current.contains(path, true)) {
                if (current.isConfigurationSection(path) != defaults.isConfigurationSection(path)) {
                    skipPrefix = path + sep;
                }
                continue;
            }
            if (underFree(path, sep, patterns, true) && freeRootPresent(current, path, sep, patterns)) {
                continue;
            }
            Object value = defaults.get(path);
            if (value instanceof ConfigurationSection section && underFree(path, sep, patterns, true)) {
                // 無かった free の節は、既定の中身ごと写す。
                current.createSection(path);
                copyComments(defaults, current, path);
                for (String child : section.getKeys(true)) {
                    String full = path + sep + child;
                    Object v = defaults.get(full);
                    if (v instanceof ConfigurationSection) {
                        current.createSection(full);
                    } else {
                        current.set(full, v);
                    }
                    copyComments(defaults, current, full);
                }
                added.add(path);
                skipPrefix = path + sep;
                continue;
            }
            if (value instanceof ConfigurationSection section) {
                if (!section.getKeys(false).isEmpty()) {
                    current.createSection(path);
                    copyComments(defaults, current, path);
                    continue;
                }
                current.createSection(path);
            } else {
                current.set(path, value);
            }
            copyComments(defaults, current, path);
            added.add(path);
        }
        return new Result(added, removed, conflicts);
    }

    private static void copyComments(YamlConfiguration from, YamlConfiguration to, String path) {
        to.setComments(path, from.getComments(path));
        to.setInlineComments(path, from.getInlineComments(path));
    }

    /** path が free の節の「中」にあるか。includeRoot なら節そのものも含む。 */
    private static boolean underFree(String path, char sep, List<String[]> patterns, boolean includeRoot) {
        String[] parts = split(path, sep);
        for (String[] pattern : patterns) {
            if (parts.length < pattern.length || (!includeRoot && parts.length == pattern.length)) {
                continue;
            }
            if (matches(parts, pattern)) {
                return true;
            }
        }
        return false;
    }

    /** free の節が手元にすでにあるか（あれば中身は人のものなので足さない）。 */
    private static boolean freeRootPresent(YamlConfiguration current, String path, char sep, List<String[]> patterns) {
        String[] parts = split(path, sep);
        for (String[] pattern : patterns) {
            if (parts.length >= pattern.length && matches(parts, pattern)) {
                String root = String.join(String.valueOf(sep), Arrays.copyOf(parts, pattern.length));
                if (current.contains(root, true)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matches(String[] parts, String[] pattern) {
        for (int i = 0; i < pattern.length; i++) {
            if (!pattern[i].equals("*") && !pattern[i].equals(parts[i])) {
                return false;
            }
        }
        return true;
    }

    private static String[] split(String path, char sep) {
        return path.split(java.util.regex.Pattern.quote(String.valueOf(sep)), -1);
    }

    private static String show(String path) {
        return path.replace(SEP, '.');
    }
}
