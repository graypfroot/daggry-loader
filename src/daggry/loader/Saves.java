package daggry.loader;

import daggry.api.Data;
import daggry.api.Place;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;

final class Saves {
    private static final LevelResource FOLDER = new LevelResource("daggry");
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Map<String, File> open = new HashMap<>();
    private static Path folder;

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
        open.clear();
        folder = server.getWorldPath(FOLDER);
    }

    static synchronized void close() {
        save();
        open.clear();
        folder = null;
    }

    static synchronized void save() {
        for (File file : open.values()) {
            if (!file.changed) continue;
            try {
                Files.createDirectories(file.path.getParent());
                Path next = file.path.resolveSibling(file.path.getFileName() + ".new");
                Files.writeString(next, JSON.toJson(file.all));
                Files.move(next, file.path, StandardCopyOption.REPLACE_EXISTING);
                file.changed = false;
            } catch (IOException error) {
                Log.bad("couldn't save " + file.path, error);
            }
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
        if (folder == null) throw new IllegalStateException("data() only works while a world is open");
        File file = open.get(mod);
        if (file == null) open.put(mod, file = read(folder.resolve(mod + ".json")));
        return file;
    }

    private static File read(Path path) {
        if (!Files.exists(path)) return new File(path, new JsonObject());
        try {
            JsonObject all = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            for (var part : all.entrySet()) part.getValue().getAsJsonObject();
            return new File(path, all);
        } catch (JsonParseException | IllegalStateException broken) {
            Path aside = path.resolveSibling(path.getFileName() + ".broken-" + System.currentTimeMillis());
            try {
                Files.move(path, aside);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
            Log.bad(path.getFileName() + " can't be read, kept it as " + aside.getFileName() + " and started a new one", null);
            return new File(path, new JsonObject());
        } catch (IOException error) {
            throw new UncheckedIOException("couldn't read " + path, error);
        }
    }
}
