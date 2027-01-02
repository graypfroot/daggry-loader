package daggry.loader;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.stream.Stream;

final class Errors {
    private static final int MOST = 10_000;
    private static final Map<String, String> all = new ConcurrentSkipListMap<>();

    static void set(Path file, String text) {
        all.put(file.getFileName().toString(), clean(text));
        Side.now.errors();
    }

    static void add(LoadedMod mod, String text) {
        if (mod.file != null) add(mod.file, text);
    }

    static void add(Path file, String text) {
        all.merge(file.getFileName().toString(), clean(text), (before, now) -> before.contains(now) || before.length() > MOST ? before : before + "\n\n" + now);
        Side.now.errors();
    }

    static void clear(Path file) {
        if (all.remove(file.getFileName().toString()) != null) Side.now.errors();
    }

    static void tidy() {
        if (all.keySet().removeIf(name -> !name.endsWith(".java") && gone(name.replaceFirst("\\.txt$", "")))) Side.now.errors();
    }

    private static boolean gone(String id) {
        LoadedMod mod = Mods.byId(id);
        return (mod == null || mod.file == null) && Choices.failed.values().stream().noneMatch(one -> one.id.equals(id));
    }

    static boolean none() {
        return all.isEmpty();
    }

    static String text() {
        return String.join("\n\n", all.values());
    }

    static String title() {
        long count = all.keySet().stream().map(Errors::file).distinct().count();
        return count == 1 ? "1 mod has an error" : count + " mods have errors";
    }

    private static String file(String name) {
        String id = name.replaceFirst("\\.txt$", "");
        return Stream.concat(Mods.all.stream(), Choices.failed.values().stream()).filter(mod -> mod.file != null && mod.id.equals(id)).findFirst().map(mod -> mod.file.getFileName().toString()).orElse(name);
    }

    private static String clean(String text) {
        return text.replace("\r", "").replace("\t", "    ");
    }
}
