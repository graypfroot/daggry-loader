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
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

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
        return new Part(mod.id, player);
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

    private record Part(String mod, String key) implements Data {
        private JsonObject values() {
            JsonElement values = file(mod).all.get(key);
            return values == null ? new JsonObject() : values.getAsJsonObject();
        }

        private void put(String name, JsonElement value) {
            synchronized (Saves.class) {
                File file = file(mod);
                if (!file.all.has(key)) file.all.add(key, new JsonObject());
                file.all.getAsJsonObject(key).add(name, value);
                file.changed = true;
            }
        }

        private JsonElement get(String name) {
            synchronized (Saves.class) {
                return values().get(name);
            }
        }

        private IllegalArgumentException wrong(String name, String what) {
            return new IllegalArgumentException("saved value " + name + " isn't " + what);
        }

        @Override
        public boolean has(String name) {
            return get(name) != null;
        }

        @Override
        public void remove(String name) {
            synchronized (Saves.class) {
                if (values().remove(name) != null) file(mod).changed = true;
            }
        }

        @Override
        public Set<String> names() {
            synchronized (Saves.class) {
                return new TreeSet<>(values().keySet());
            }
        }

        @Override
        public void set(String name, String value) {
            if (value == null) remove(name);
            else put(name, new JsonPrimitive(value));
        }

        @Override
        public void set(String name, int value) {
            put(name, new JsonPrimitive(value));
        }

        @Override
        public void set(String name, double value) {
            if (!Double.isFinite(value)) throw new IllegalArgumentException("can't save " + value + " as " + name);
            put(name, new JsonPrimitive(value));
        }

        @Override
        public void set(String name, boolean value) {
            put(name, new JsonPrimitive(value));
        }

        @Override
        public void set(String name, Place place) {
            if (place == null) {
                remove(name);
                return;
            }
            check(place);
            put(name, JSON.toJsonTree(place));
        }

        private JsonPrimitive simple(String name, String what) {
            JsonElement value = get(name);
            if (value == null) return null;
            if (!value.isJsonPrimitive()) throw wrong(name, what);
            return value.getAsJsonPrimitive();
        }

        @Override
        public String text(String name, String otherwise) {
            JsonPrimitive value = simple(name, "text");
            return value == null ? otherwise : value.getAsString();
        }

        @Override
        public int number(String name, int otherwise) {
            JsonPrimitive value = simple(name, "a number");
            if (value == null) return otherwise;
            if (!value.isNumber()) throw wrong(name, "a number");
            return (int) value.getAsDouble();
        }

        @Override
        public double decimal(String name, double otherwise) {
            JsonPrimitive value = simple(name, "a number");
            if (value == null) return otherwise;
            if (!value.isNumber()) throw wrong(name, "a number");
            return value.getAsDouble();
        }

        @Override
        public boolean yes(String name, boolean otherwise) {
            JsonPrimitive value = simple(name, "true or false");
            if (value == null) return otherwise;
            if (!value.isBoolean()) throw wrong(name, "true or false");
            return value.getAsBoolean();
        }

        @Override
        public Place place(String name, Place otherwise) {
            JsonElement value = get(name);
            if (value == null) return otherwise;
            if (!value.isJsonObject()) throw wrong(name, "a place");
            Place place = JSON.fromJson(value, Place.class);
            if (place.world() == null) throw wrong(name, "a place");
            return place;
        }
    }
}
