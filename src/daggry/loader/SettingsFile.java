package daggry.loader;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class SettingsFile {
    static final int BIGGEST = 1_000_000;
    private static final String NORMALLY = "# normally ";
    private static final List<Charset> MARKED = List.of(StandardCharsets.UTF_8, StandardCharsets.UTF_16LE, StandardCharsets.UTF_16BE);

    private record Found(String name, int from) {}

    private final List<String> lines = new ArrayList<>();
    private final String end;
    private Charset letters;
    private boolean marked;
    byte[] saved;
    String stamp;

    private SettingsFile(String text, Charset letters, boolean marked) {
        this.letters = letters;
        this.marked = marked;
        int at = 0, windows = 0, others = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\n' && c != '\r') continue;
            boolean both = c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n';
            if (both) windows++;
            else others++;
            if (both) i++;
            lines.add(text.substring(at, i + 1));
            at = i + 1;
        }
        if (at < text.length()) lines.add(text.substring(at));
        end = windows + others == 0 ? System.lineSeparator() : windows >= others ? "\r\n" : "\n";
    }

    static SettingsFile fresh(String title) {
        SettingsFile file = new SettingsFile("", StandardCharsets.UTF_8, false);
        file.lines.add("# settings for " + title + file.end);
        file.lines.add("# they count as soon as you save. delete a line to get the normal one back" + file.end);
        return file;
    }

    static SettingsFile read(byte[] bytes) {
        SettingsFile file = open(bytes);
        if (file != null) file.saved = bytes;
        return file;
    }

    private static SettingsFile open(byte[] bytes) {
        if (bytes.length > BIGGEST) return null;
        for (Charset one : MARKED) {
            byte[] mark = "\uFEFF".getBytes(one);
            if (bytes.length >= mark.length && Arrays.equals(mark, 0, mark.length, bytes, 0, mark.length)) return open(Arrays.copyOfRange(bytes, mark.length, bytes.length), one, true);
        }
        for (String name : List.of("UTF-8", System.getProperty("native.encoding", "UTF-8"), "windows-1252", "ISO-8859-1")) {
            SettingsFile file = Charset.isSupported(name) ? open(bytes, Charset.forName(name), false) : null;
            if (file != null) return file;
        }
        return null;
    }

    private static SettingsFile open(byte[] bytes, Charset letters, boolean marked) {
        String text = new String(bytes, letters);
        return text.indexOf(0) >= 0 || !Arrays.equals(text.getBytes(letters), bytes) ? null : new SettingsFile(text, letters, marked);
    }

    byte[] bytes() {
        String text = String.join("", lines);
        if (!letters.newEncoder().canEncode(text)) letters = StandardCharsets.UTF_8;
        return ((marked ? "\uFEFF" : "") + text).getBytes(letters);
    }

    private static boolean space(char c) {
        return c <= ' ' || Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\uFEFF' || c == '\u200B';
    }

    static String trim(String text) {
        int from = 0, to = text.length();
        while (from < to && space(text.charAt(from))) from++;
        while (to > from && space(text.charAt(to - 1))) to--;
        return text.substring(from, to);
    }

    static String cut(String text) {
        return text.length() > 40 ? text.substring(0, 40) + "..." : text;
    }

    private static String name(String written) {
        String name = trim(written);
        if (name.length() > 1 && name.startsWith("\"") && name.endsWith("\"")) name = trim(name.substring(1, name.length() - 1));
        name = name.toLowerCase(Locale.ROOT).replaceAll("[\\s\\u00A0-]+", "_");
        return name.matches("[a-z0-9_]+") ? name : null;
    }

    private static boolean note(String line) {
        return line.isEmpty() || line.startsWith("#") || line.startsWith("//") || line.startsWith(";") || line.startsWith("[") && line.endsWith("]") || line.equals("{") || line.equals("}");
    }

    private static Found find(String line) {
        if (note(trim(line))) return null;
        int is = line.indexOf('='), colon = line.indexOf(':');
        int at = is < 0 ? colon : colon < 0 ? is : Math.min(is, colon);
        String name = at < 0 ? null : name(line.substring(0, at));
        if (name == null) return null;
        at++;
        while (at < line.length() && space(line.charAt(at)) && line.charAt(at) != '\n' && line.charAt(at) != '\r') at++;
        return new Found(name, at);
    }

    private int at(String name) {
        for (int i = lines.size() - 1; i >= 0; i--) {
            Found found = find(lines.get(i));
            if (found != null && found.name.equals(name)) return i;
        }
        return -1;
    }

    int line(String name) {
        return at(name) + 1;
    }

    String get(String name) {
        int at = at(name);
        return at < 0 ? null : trim(lines.get(at).substring(find(lines.get(at)).from));
    }

    Map<Integer, String> problems(Iterable<String> known) {
        Map<Integer, String> problems = new LinkedHashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = trim(lines.get(i));
            if (note(line)) continue;
            Found found = find(lines.get(i));
            if (found == null) {
                problems.put(i + 1, "can't read \"" + cut(line) + "\", it has to look like name = value");
                continue;
            }
            boolean there = false;
            String close = null;
            for (String one : known) {
                there |= one.equals(found.name);
                if (close == null && near(one, found.name)) close = one;
            }
            if (!there) problems.put(i + 1, "there's no setting called " + cut(found.name) + (close == null ? "" : ", maybe " + close));
            else if (at(found.name) != i) problems.put(i + 1, found.name + " is in there again in line " + line(found.name) + ", that one counts");
        }
        return problems;
    }

    private static boolean near(String a, String b) {
        if (a.replace("_", "").equals(b.replace("_", ""))) return true;
        int most = Math.max(a.length(), b.length()) < 4 ? 1 : 2;
        if (Math.abs(a.length() - b.length()) > most) return false;
        int[] before = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) before[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int[] now = new int[b.length() + 1];
            now[0] = i;
            for (int j = 1; j <= b.length(); j++) now[j] = Math.min(Math.min(now[j - 1], before[j]) + 1, before[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            before = now;
        }
        return before[b.length()] <= most;
    }

    private static String ending(String line) {
        return line.endsWith("\r\n") ? "\r\n" : line.endsWith("\n") ? "\n" : line.endsWith("\r") ? "\r" : "";
    }

    void set(ModSetting setting, Object value) {
        int at = at(setting.name);
        String line = lines.get(at), start = line.substring(0, find(line).from), old = get(setting.name);
        lines.set(at, start + (old.isEmpty() && !space(start.charAt(start.length() - 1)) ? " " : "") + setting.write(value) + setting.behind(old) + ending(line));
    }

    void add(ModSetting setting, String after) {
        int at = after == null ? -1 : at(after), to = lines.size();
        if (at >= 0) {
            to = at + 1;
            while (to < lines.size() && !trim(lines.get(to)).isEmpty() && note(trim(lines.get(to)))) to++;
            if (to < lines.size() && !trim(lines.get(to)).isEmpty()) to = at + 1;
        }
        if (to > 0 && ending(lines.get(to - 1)).isEmpty()) lines.set(to - 1, lines.get(to - 1) + end);
        List<String> block = new ArrayList<>();
        if (to > 0 && !trim(lines.get(to - 1)).isEmpty()) block.add(end);
        for (String line : setting.about) block.add("# " + line + end);
        block.add(NORMALLY + setting.normally(setting.normal) + end);
        block.add(setting.name + " = " + setting.write(setting.normal) + end);
        if (to < lines.size() && !trim(lines.get(to)).isEmpty()) block.add(end);
        lines.addAll(to, block);
    }

    String normally(String name) {
        int at = at(name) - 1;
        String above = at < 0 ? "" : trim(lines.get(at));
        return above.startsWith(NORMALLY) ? above.substring(NORMALLY.length()) : null;
    }

    void normally(ModSetting setting, boolean ours) {
        int at = at(setting.name);
        if (ours) lines.remove(--at);
        lines.add(at, NORMALLY + setting.normally(setting.normal) + end);
    }
}
