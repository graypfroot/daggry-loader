package daggry.loader;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

final class Choices {
    private static final int MOST_TOLD = 5, TRIES = 5, PAUSE = 50, FRESH = 2000;
    private static final String UNREAD = "?";
    private static final Map<Path, String> almost = new HashMap<>(), told = new HashMap<>();
    static final Map<Path, LoadedMod> failed = new ConcurrentHashMap<>();

    static Path file(LoadedMod mod) {
        return mod.files.resolveSibling(mod.id + ".txt");
    }

    private static SettingsFile read(LoadedMod mod) throws IOException {
        Path file = file(mod);
        for (int left = TRIES;; left--) {
            String stamp = Reload.stamp(file);
            try {
                if (Files.isDirectory(file)) throw new IOException("it's a folder");
                SettingsFile read = Files.exists(file) && Files.size(file) > SettingsFile.BIGGEST ? null : SettingsFile.read(Files.readAllBytes(file));
                if (read == null) throw new IOException("it isn't a text file");
                read.stamp = stamp;
                return read;
            } catch (NoSuchFileException none) {
                return SettingsFile.fresh(mod.id);
            } catch (FileSystemException busy) {
                if (left == 0) throw busy;
                try {
                    Thread.sleep(PAUSE);
                } catch (InterruptedException stop) {
                    throw busy;
                }
            }
        }
    }

    private static boolean write(LoadedMod mod, SettingsFile file) throws IOException {
        Path to = Files.exists(file(mod)) ? file(mod).toRealPath() : file(mod), next = Disk.next(to);
        byte[] bytes = file.bytes();
        if (Arrays.equals(bytes, file.saved)) return true;
        try {
            Disk.write(next, bytes);
            String stamp = Reload.stamp(next);
            return Disk.patiently(() -> {
                if (!Arrays.equals(file.saved, Files.exists(to) ? Files.readAllBytes(to) : null)) return false;
                Files.move(next, to, StandardCopyOption.ATOMIC_MOVE);
                file.saved = bytes;
                file.stamp = stamp;
                return true;
            });
        } finally {
            Files.deleteIfExists(next);
        }
    }

    private static SettingsFile open(LoadedMod mod) {
        try {
            return read(mod);
        } catch (IOException error) {
            LoadedMod old = Mods.byId(mod.id);
            SettingsFile file = old == null || old.written == null ? SettingsFile.fresh(mod.id) : old.written;
            file.stamp = UNREAD;
            unread(mod, file, error);
            return file;
        }
    }

    private static void unread(LoadedMod mod, SettingsFile now, IOException error) {
        bad(file(mod), "couldn't read " + file(mod).getFileName() + ", " + why(error) + (now.saved == null ? ". using the normal settings" : ". nothing changed"));
    }

    static synchronized Object value(ModSetting setting) {
        if (setting.mod.written == null) setting.mod.written = open(setting.mod);
        SettingsFile file = setting.mod.written;
        String written = file.get(setting.name);
        if (written == null || setting.untouched(written, file.normally(setting.name))) return setting.normal;
        try {
            return setting.read(written);
        } catch (ModSetting.Unfit wrong) {
            return setting.normal;
        }
    }

    static void loaded(LoadedMod mod) {
        for (ModSetting setting : mod.settings) setting.now = value(setting);
    }

    static List<ModSetting> shown(LoadedMod mod) {
        return mod.settings.stream().filter(setting -> !setting.theirs || !Mods.server()).toList();
    }

    static Stream<String> mods() {
        return Mods.all.stream().filter(mod -> !shown(mod).isEmpty()).map(mod -> mod.id);
    }

    static Stream<String> names(String id) {
        LoadedMod mod = Mods.byId(id);
        return mod == null ? Stream.empty() : shown(mod).stream().map(setting -> setting.name);
    }

    static Stream<String> values(String id, String name) {
        LoadedMod mod = Mods.byId(id);
        return mod == null ? Stream.empty() : shown(mod).stream().filter(setting -> setting.name.equals(name)).flatMap(setting -> setting.kind == ModSetting.Kind.YES ? Stream.of("on", "off") : setting.choices != null ? setting.choices.stream() : Stream.of(setting.write(setting.now)));
    }

    static synchronized void finish(LoadedMod mod) {
        Path path = file(mod);
        SettingsFile file = mod.written;
        if (file == null) {
            told.remove(path);
            Errors.clear(path);
            return;
        }
        if (UNREAD.equals(file.stamp)) return;
        boolean busy = Math.abs(System.currentTimeMillis() - path.toFile().lastModified()) < FRESH;
        try {
            if (!busy && fill(mod, file) && !write(mod, file)) return;
        } catch (IOException error) {
            Log.bad("couldn't save " + path + ", " + why(error), null);
            if (file.saved != null) file = SettingsFile.read(file.saved);
        }
        problems(mod, file);
    }

    private static boolean fill(LoadedMod mod, SettingsFile file) {
        boolean changed = false;
        String after = null;
        for (ModSetting setting : shown(mod)) {
            String written = file.get(setting.name), normally = file.normally(setting.name);
            if (written == null) {
                file.add(setting, after);
                changed = true;
            } else if (normally != null && !normally.equals(setting.normally(setting.normal))) {
                if (setting.untouched(written, normally)) file.set(setting, setting.normal);
                file.normally(setting, setting.ours(written, normally));
                changed = true;
            }
            after = setting.name;
        }
        return changed;
    }

    private static String why(IOException error) {
        if (error.getClass() == FileSystemException.class && ((FileSystemException) error).getReason() != null) return ((FileSystemException) error).getReason().strip();
        return error.getMessage() == null || error instanceof FileSystemException ? error.getClass().getSimpleName().replace("Exception", "").replaceAll("(?<=[a-z])(?=[A-Z])", " ").toLowerCase(Locale.ROOT) : error.getMessage();
    }

    private static void bad(Path file, String text) {
        Errors.set(file, text);
        if (text.equals(told.put(file, text))) return;
        Log.bad(text, null);
        Side.now.show(text, true);
    }

    private static void problems(LoadedMod mod, SettingsFile file) {
        Path path = file(mod);
        Errors.clear(path);
        String where = path.getFileName() + " line ";
        Map<Integer, String> bad = new TreeMap<>();
        file.problems(mod.settings.stream().map(setting -> setting.name).toList()).forEach((line, text) -> {
            if (text.startsWith("there's no") && !text.contains(", maybe ")) Log.say(where + line + ": " + text);
            else bad.put(line, text);
        });
        for (ModSetting setting : shown(mod)) {
            String written = file.get(setting.name);
            if (written == null || setting.untouched(written, file.normally(setting.name))) continue;
            try {
                setting.read(written);
            } catch (ModSetting.Unfit wrong) {
                bad.put(file.line(setting.name), wrong.getMessage() + ". using " + ModSetting.show(setting.normal));
            }
        }
        if (bad.isEmpty()) told.remove(path);
        if (bad.isEmpty()) return;
        int more = bad.size() - MOST_TOLD;
        bad(path, bad.entrySet().stream().limit(MOST_TOLD).map(one -> where + one.getKey() + ": " + one.getValue()).collect(Collectors.joining("\n")) + (more > 0 ? "\nand " + more + " more" : ""));
    }

    static void look() {
        for (LoadedMod mod : Mods.all) if (mod.file != null && !mod.settings.isEmpty()) look(mod);
        for (LoadedMod mod : failed.values()) retry(mod);
    }

    private static synchronized void retry(LoadedMod mod) {
        if (mod.written == null) return;
        String stamp = String.valueOf(Reload.stamp(file(mod)));
        if (mod.tried == null) mod.tried = UNREAD.equals(mod.written.stamp) ? stamp : String.valueOf(mod.written.stamp);
        if (!stamp.equals(mod.tried) && stamp.equals(almost.put(mod.file, stamp))) again(mod, false);
    }

    private static synchronized void look(LoadedMod mod) {
        Path path = file(mod);
        String stamp = Reload.stamp(path);
        boolean gone = stamp == null && !Files.exists(path);
        if (Mods.byId(mod.id) != mod || gone && !Files.exists(mod.file) || Objects.equals(stamp, mod.written.stamp)) return;
        if (!String.valueOf(stamp).equals(almost.put(path, String.valueOf(stamp)))) return;
        try {
            SettingsFile file = read(mod);
            if (gone && fill(mod, file)) write(mod, file);
            told.remove(path);
            problems(mod, file);
            took(mod, file, false);
        } catch (IOException error) {
            unread(mod, mod.written, error);
        }
    }

    static synchronized String change(LoadedMod mod, Map<ModSetting, String> wanted) {
        try {
            for (int left = TRIES; left > 0; left--) {
                SettingsFile file = read(mod);
                fill(mod, file);
                for (var one : wanted.entrySet()) {
                    if (one.getValue().chars().anyMatch(Character::isISOControl)) return one.getKey().name + " has to fit in one line";
                    file.set(one.getKey(), one.getKey().read(one.getValue()));
                }
                if (!write(mod, file)) continue;
                problems(mod, file);
                took(mod, file, true);
                return null;
            }
            return file(mod).getFileName() + " is being changed right now, try again";
        } catch (ModSetting.Unfit wrong) {
            return wrong.getMessage();
        } catch (IOException error) {
            return "couldn't save " + file(mod).getFileName() + ", " + why(error);
        }
    }

    private static boolean take(LoadedMod mod, SettingsFile file, List<String> changed) {
        boolean again = false;
        Map<ModSetting, Object> before = new HashMap<>();
        for (ModSetting setting : mod.settings) before.put(setting, value(setting));
        mod.written = file;
        for (ModSetting setting : mod.settings) {
            Object value = value(setting);
            if (setting.early) again |= !value.equals(setting.now) || !value.equals(before.get(setting));
            if (setting.early || value.equals(setting.now)) continue;
            setting.now = value;
            changed.add(setting.name + (setting.free() ? " changed" : " is " + ModSetting.show(value) + " now"));
        }
        return again;
    }

    private static void took(LoadedMod mod, SettingsFile file, boolean sure) {
        List<String> changed = new ArrayList<>();
        boolean again = take(mod, file, changed);
        if (mod.half != null) again |= take(mod.half, file, new ArrayList<>());
        if (!changed.isEmpty() && sure) Log.say(mod.id + ": " + String.join(", ", changed));
        else if (!changed.isEmpty()) Reload.tell(mod.id + ": " + String.join(", ", changed), false);
        if (again) again(mod, sure);
    }

    private static void again(LoadedMod mod, boolean sure) {
        failed.remove(mod.file);
        Reload.When when = Side.now.when();
        Reload.again(mod.file, sure || when == Reload.When.NOW);
        if (!sure && when != Reload.When.NOW) Reload.tell(file(mod).getFileName() + " changed, " + (when == Reload.When.ASK ? "/daggry reload loads it" : "it loads when you leave this server"), false);
    }

    static Map<String, String> early(LoadedMod mod) {
        Map<String, String> early = new TreeMap<>();
        for (ModSetting setting : mod.settings) {
            if (!setting.early || setting.theirs) continue;
            early.put(setting.name, setting.free() ? "?" + Integer.toHexString(setting.now.hashCode() & 0xff) : ModSetting.show(setting.now));
        }
        return early;
    }

    static String others(LoadedMod ours, JsonObject theirs) {
        List<String> others = new ArrayList<>();
        if (ours != null && theirs != null && theirs.get("settings") instanceof JsonObject all) early(ours).forEach((name, mine) -> {
            if (!all.has(name) || !all.get(name).isJsonPrimitive() || all.get(name).getAsString().equals(mine)) return;
            String value = all.get(name).getAsString();
            others.add(name + " = " + (value.startsWith("?") ? "what the server has" : SettingsFile.cut(value)));
        });
        return String.join(", ", others);
    }
}
