package daggry.loader;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;

final class Errors {
    private static final int MOST = 10_000;
    private static final Map<String, String> all = new ConcurrentSkipListMap<>();

    static void set(Path file, String text) {
        all.put(file.getFileName().toString(), clean(text));
        Side.now.errors();
    }

    static void add(LoadedMod mod, String text) {
        if (mod.file == null) return;
        all.merge(mod.file.getFileName().toString(), clean(text), (before, now) -> before.contains(now) || before.length() > MOST ? before : before + "\n\n" + now);
        Side.now.errors();
    }

    static void clear(Path file) {
        if (all.remove(file.getFileName().toString()) != null) Side.now.errors();
    }

    static boolean none() {
        return all.isEmpty();
    }

    static String text() {
        return String.join("\n\n", all.values());
    }

    static String title() {
        int count = all.size();
        return count == 1 ? "1 mod has an error" : count + " mods have errors";
    }

    private static String clean(String text) {
        return text.replace("\r", "").replace("\t", "    ");
    }
}
