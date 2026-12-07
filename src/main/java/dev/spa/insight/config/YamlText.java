package dev.spa.insight.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ブロック形式の YAML を行のまま扱う。キーの位置（コメントを含む範囲）を調べ、元の書き方を崩さずに行を差し込み・取り除く。
 * 一覧（- の行）の中や、| > の複数行の値の中はキーとして読まない。結果が正しいかは呼び出し側が読み直して確かめる。
 */
final class YamlText {

    /** 1つのキーの範囲。commentStart〜end（両端を含む）が、上のコメントからそのキーの中身の最後の行まで。 */
    record Block(String path, int indent, int commentStart, int line, int end) {
    }

    final List<String> lines;
    final Map<String, Block> blocks = new LinkedHashMap<>();
    private final char sep;

    YamlText(String text, char sep) {
        this.sep = sep;
        this.lines = new ArrayList<>(List.of(text.split("\n", -1)));
        index();
    }

    String text() {
        return String.join("\n", lines);
    }

    private static int indentOf(String line) {
        int i = 0;
        while (i < line.length() && line.charAt(i) == ' ') {
            i++;
        }
        return i;
    }

    private static boolean blankOrComment(String line) {
        String t = line.trim();
        return t.isEmpty() || t.startsWith("#");
    }

    /** キー行なら [キー, 値の部分] を返す。 */
    static String[] parseKey(String line) {
        String t = line.substring(indentOf(line));
        if (t.isEmpty() || t.startsWith("#") || t.startsWith("-") || t.startsWith("{") || t.startsWith("[")) {
            return null;
        }
        String key;
        int after;
        if (t.startsWith("\"") || t.startsWith("'")) {
            char q = t.charAt(0);
            int i = 1;
            StringBuilder sb = new StringBuilder();
            while (i < t.length()) {
                char c = t.charAt(i);
                if (q == '\'' && c == '\'' && i + 1 < t.length() && t.charAt(i + 1) == '\'') {
                    sb.append('\'');
                    i += 2;
                    continue;
                }
                if (q == '"' && c == '\\' && i + 1 < t.length()) {
                    sb.append(t.charAt(i + 1));
                    i += 2;
                    continue;
                }
                if (c == q) {
                    break;
                }
                sb.append(c);
                i++;
            }
            if (i >= t.length()) {
                return null;
            }
            int colon = i + 1;
            while (colon < t.length() && t.charAt(colon) == ' ') {
                colon++;
            }
            if (colon >= t.length() || t.charAt(colon) != ':') {
                return null;
            }
            key = sb.toString();
            after = colon + 1;
        } else {
            int colon = -1;
            for (int i = 0; i < t.length(); i++) {
                if (t.charAt(i) == ':' && (i + 1 == t.length() || t.charAt(i + 1) == ' ')) {
                    colon = i;
                    break;
                }
                if (t.charAt(i) == ' ' && i + 1 < t.length() && t.charAt(i + 1) == '#') {
                    return null;
                }
            }
            if (colon <= 0) {
                return null;
            }
            key = t.substring(0, colon).trim();
            after = colon + 1;
        }
        if (after > t.length()) {
            after = t.length();
        }
        return new String[]{key, t.substring(after).trim()};
    }

    private void index() {
        List<int[]> stackIndent = new ArrayList<>();
        List<String> stackKey = new ArrayList<>();
        List<Integer> stackLine = new ArrayList<>();
        int listIndent = -1;
        int blockIndent = -1;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (blankOrComment(line)) {
                continue;
            }
            int ind = indentOf(line);
            boolean dash = line.substring(ind).startsWith("-");
            if (blockIndent >= 0) {
                if (ind > blockIndent) {
                    continue;
                }
                blockIndent = -1;
            }
            if (listIndent >= 0) {
                if (ind > listIndent || (ind == listIndent && dash)) {
                    continue;
                }
                listIndent = -1;
            }
            if (dash) {
                listIndent = ind;
                continue;
            }
            String[] kv = parseKey(line);
            if (kv == null) {
                continue;
            }
            while (!stackIndent.isEmpty() && stackIndent.get(stackIndent.size() - 1)[0] >= ind) {
                close(stackKey, stackIndent, stackLine, i);
            }
            stackIndent.add(new int[]{ind});
            stackKey.add(kv[0]);
            stackLine.add(i);
            if (kv[1].startsWith("|") || kv[1].startsWith(">")) {
                blockIndent = ind;
            }
        }
        while (!stackIndent.isEmpty()) {
            close(stackKey, stackIndent, stackLine, lines.size());
        }
    }

    private void close(List<String> keys, List<int[]> indents, List<Integer> starts, int limit) {
        int top = keys.size() - 1;
        String path = String.join(String.valueOf(sep), keys);
        int line = starts.get(top);
        int end = limit - 1;
        while (end > line && blankOrComment(lines.get(end))) {
            end--;
        }
        int c = line;
        while (c - 1 >= 0 && lines.get(c - 1).trim().startsWith("#")) {
            c--;
        }
        blocks.put(path, new Block(path, indents.get(top)[0], c, line, end));
        keys.remove(top);
        indents.remove(top);
        starts.remove(top);
    }

    /** 範囲の行を、インデントをずらして取り出す。 */
    List<String> extract(Block b, int newIndent) {
        int delta = newIndent - b.indent();
        List<String> out = new ArrayList<>();
        for (int i = b.commentStart(); i <= b.end(); i++) {
            String l = lines.get(i);
            if (l.trim().isEmpty()) {
                out.add("");
            } else if (delta >= 0) {
                out.add(" ".repeat(delta) + l);
            } else {
                int cut = Math.min(-delta, indentOf(l));
                out.add(l.substring(cut));
            }
        }
        return out;
    }
}
