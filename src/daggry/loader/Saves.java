package daggry.loader;

import daggry.api.Data;
import daggry.api.Place;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

final class Saves {
    private static final LevelResource FOLDER = new LevelResource("daggry");
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Map<String, File> open = new HashMap<>();
    private static final Map<String, Holding> boxes = new HashMap<>();
    private static final String NEW = ".json.new";
    private static Path folder;
    private static long opened;
    private static boolean stored;

    private record Holding(String mod, String owner, String name, Box box) {}

    private static final class File {
        final Path path;
        final JsonObject all;
        boolean changed;

        File(Path path, JsonObject all) {
            this.path = path;
            this.all = all;
        }
    }

    static synchronized void open(MinecraftServer server) {
        forget();
        folder = server.getWorldPath(FOLDER);
        opened = server.overworld().getGameTime();
        leftovers();
    }

    private static void leftovers() {
        if (folder == null || !Files.isDirectory(folder)) return;
        try (var all = Files.list(folder)) {
            for (String name : all.map(one -> one.getFileName().toString()).filter(one -> one.endsWith(NEW)).toList()) {
                try {
                    file(name.substring(0, name.length() - NEW.length()));
                } catch (RuntimeException error) {
                    Log.bad("couldn't look at " + folder.resolve(name) + ". if something else has it open, close that and open the world again", error);
                }
            }
        } catch (IOException | RuntimeException error) {
            Log.bad("couldn't look for unfinished saves in " + folder, error);
        }
    }

    static synchronized void close() {
        save();
        forget();
        folder = null;
    }

    private static void forget() {
        boxes.values().forEach(one -> one.box.gone = true);
        boxes.clear();
        open.clear();
        stored = false;
    }

    private static JsonObject part(JsonObject of, String name) {
        if (!of.has(name)) of.add(name, new JsonObject());
        return of.getAsJsonObject(name);
    }

    private static void store(Holding one) {
        if (!one.box.dirty) return;
        JsonObject to = part(part(file(one.mod).all, "slots"), one.owner), now = one.box.save();
        if (now == null) to.remove(one.name);
        else to.add(one.name, now);
        file(one.mod).changed = stored = true;
    }

    private static void storeAll() {
        for (Holding one : boxes.values()) {
            try {
                store(one);
            } catch (RuntimeException error) {
                Log.bad("couldn't save the slots \"" + one.name + "\" of " + one.mod, error);
            }
        }
    }

    static Supplier<Box> box(LoadedMod mod, String owner, String name, int size) {
        ModMenu.size(size);
        String key = mod.id + "/" + owner + "/" + name;
        return () -> {
            synchronized (Saves.class) {
                Holding now = boxes.get(key);
                if (now != null && now.box.getContainerSize() == size) return now.box;
                if (now != null) {
                    store(now);
                    now.box.close();
                }
                Box made = new Box(size, null, part(part(file(mod.id).all, "slots"), owner).getAsJsonObject(name), () -> {});
                boxes.put(key, new Holding(mod.id, owner, name, made));
                return made;
            }
        };
    }

    static synchronized void left() {
        storeAll();
        MinecraftServer server = Live.server();
        if (stored && !server.isDedicatedServer()) {
            server.saveEverything(true, false, false);
        } else {
            if (stored) server.getPlayerList().saveAll();
            save();
        }
    }

    static synchronized void save() {
        leftovers();
        storeAll();
        stored = false;
        Map<Path, byte[]> write = new HashMap<>();
        for (File file : open.values()) {
            if (!file.changed) continue;
            try {
                part(file.all, "saved").addProperty("at", Live.server().overworld().getGameTime());
                Files.createDirectories(file.path.getParent());
                write.put(file.path, JSON.toJson(file.all).getBytes(StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException error) {
                Log.bad("couldn't save " + file.path, error);
            }
        }
        Map<Path, IOException> failed = Disk.save(write);
        for (File file : open.values()) {
            if (!write.containsKey(file.path)) continue;
            file.changed = failed.containsKey(file.path);
            if (file.changed) Log.bad("couldn't save " + file.path, failed.get(file.path));
        }
    }

    static Data of(LoadedMod mod, String player) {
        return new Kept() {
            @Override
            JsonObject values(boolean make) {
                File file = file(mod.id);
                JsonElement values = file.all.get(player);
                if (values == null) values = new JsonObject();
                if (make && !file.all.has(player)) file.all.add(player, values);
                return values.getAsJsonObject();
            }

            @Override
            void changed() {
                file(mod.id).changed = true;
            }
        };
    }

    static void check(Place place) {
        for (double n : new double[] {place.x(), place.y(), place.z(), place.yaw(), place.pitch()})
            if (!Double.isFinite(n)) throw new IllegalArgumentException("a place can't have " + n + " in it");
    }

    private static File file(String mod) {
        if (folder == null) throw new IllegalStateException("data() and slots() only work while a world is open");
        File file = open.get(mod);
        if (file == null) open.put(mod, file = read(folder.resolve(mod + ".json")));
        return file;
    }

    private static File read(Path path) {
        Path next = Disk.next(path);
        try {
            JsonObject all = parse(path), newer = parse(next);
            if (all == null && Files.exists(path)) Log.bad(path.getFileName() + " can't be read, kept it as " + aside(path, path, "broken") + (newer == null ? " and started a new one" : ""), null);
            boolean take = newer != null && (all == null || fits(newer, next, path));
            File file = new File(path, take ? newer : all == null ? new JsonObject() : all);
            if (newer == null) {
                if (Files.exists(next)) Log.bad(next.getFileName() + " was only written in part, not using it" + (all == null ? ". there's nothing else, the mod starts empty" : ""), null);
                return file;
            }
            String which = take ? path.getFileName() + " wasn't saved to the end last time, took " + next.getFileName() : next.getFileName() + " isn't from the last save of this world, not using it";
            try {
                if (take && all != null) which += ", the one before is " + Files.copy(path, beside(path, "old")).getFileName() + " now";
                if (take) Disk.move(next, path);
                else which += ", it's " + aside(next, path, "old") + " now";
                Log.say(which);
            } catch (IOException busy) {
                file.changed = true;
                Log.bad(which + ". couldn't rename it, the next save writes over it", busy);
            }
            return file;
        } catch (IOException error) {
            throw new UncheckedIOException("couldn't read " + path, error);
        }
    }

    private static Path aside(Path from, Path path, String why) throws IOException {
        Path to = beside(path, why);
        Disk.move(from, to);
        return to.getFileName();
    }

    private static Path beside(Path path, String why) {
        return path.resolveSibling(path.getFileName() + "." + why + "-" + System.currentTimeMillis());
    }

    private static boolean fits(JsonObject newer, Path next, Path path) throws IOException {
        return newer.get("saved") instanceof JsonObject saved && saved.get("at") instanceof JsonPrimitive at && at.isNumber() && at.getAsLong() <= opened && Files.getLastModifiedTime(next).compareTo(Files.getLastModifiedTime(path)) >= 0;
    }

    private static JsonObject parse(Path path) throws IOException {
        try {
            JsonObject all = JsonParser.parseString(Disk.read(path)).getAsJsonObject();
            for (var part : all.entrySet()) part.getValue().getAsJsonObject();
            return all;
        } catch (NoSuchFileException | JsonParseException | IllegalStateException nothing) {
            return null;
        }
    }
}
