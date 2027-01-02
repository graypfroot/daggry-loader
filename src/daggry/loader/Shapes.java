package daggry.loader;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Function;

final class Shapes {
    private static final List<String> PULLING = List.of("_pulling_0", "_pulling_1", "_pulling_2");
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};

    final Map<String, JsonObject> files = new TreeMap<>();
    final Map<String, Path> pictures = new TreeMap<>();
    private final Function<String, JsonObject> vanilla;
    private final boolean definitions;

    Shapes(Function<String, JsonObject> vanilla, boolean definitions) {
        this.vanilla = vanilla;
        this.definitions = definitions;
    }

    static List<String> states(ModItem item) {
        return item.kind().equals("bow") ? PULLING : List.of();
    }

    static Path picture(ModItem item, String state) {
        String name = item.texture.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return item.texture.resolveSibling((dot < 0 ? name : name.substring(0, dot)) + state + ".png");
    }

    static void check(String id, Path file, Consumer<String> tell) {
        try (InputStream in = Files.newInputStream(file)) {
            if (!Arrays.equals(in.readNBytes(PNG.length), PNG)) tell.accept(id + ": " + file + " isn't a real png, most minecraft versions can't show it. open it and save it as png");
        } catch (IOException error) {
            tell.accept(id + ": couldn't read " + file + ", " + error.getMessage());
        }
    }

    private void picture(ModItem item, String path, Path file) {
        check(item.id(), file, text -> Log.bad(text, null));
        pictures.put(path, file);
    }

    void item(ModItem item) {
        String ours = "item/" + item.path, full = item.mod.id + ":" + ours;
        String like = item.like() == null ? null : item.like().substring(10), same = "minecraft:item/" + like;
        JsonObject old = like == null ? null : vanilla.apply("models/item/" + like + ".json");
        boolean drawn = Files.isRegularFile(item.texture);
        String texture = drawn ? full : layer(old);
        if (drawn) picture(item, ours, item.texture);
        else Log.bad(item.id() + " has no picture, looked for " + item.texture + (texture == null ? "" : ". it looks like " + like + " for now"), null);

        List<String> states = drawn ? states(item).stream().filter(state -> Files.isRegularFile(picture(item, state))).toList() : List.of();
        JsonObject model = shape(old, item, texture == null ? full : texture);
        if (definitions) {
            JsonObject look = states.isEmpty() ? null : vanilla.apply("items/" + like + ".json");
            if (look == null) look = JsonParser.parseString("{\"model\":{\"type\":\"minecraft:model\",\"model\":\"" + full + "\"}}").getAsJsonObject();
            else rename(look, same, full, states);
            files.put("items/" + item.path, look);
        } else if (!states.isEmpty() && old != null && old.has("overrides")) {
            JsonArray kept = new JsonArray();
            for (JsonElement one : old.getAsJsonArray("overrides")) {
                String name = ModRecipe.full(one.getAsJsonObject().get("model").getAsString());
                if (!name.startsWith(same) || !states.contains(name.substring(same.length()))) continue;
                one.getAsJsonObject().addProperty("model", full + name.substring(same.length()));
                kept.add(one);
            }
            model.add("overrides", kept);
        }
        files.put("models/" + ours, model);
        for (String state : states) {
            JsonObject child = new JsonObject();
            child.addProperty("parent", full);
            child.add("textures", layer0(full + state));
            files.put("models/" + ours + state, child);
            picture(item, ours + state, picture(item, state));
        }
    }

    private static String layer(JsonObject model) {
        JsonObject textures = model == null ? null : model.getAsJsonObject("textures");
        return textures == null || !textures.has("layer0") ? null : textures.get("layer0").getAsString();
    }

    private static JsonObject layer0(String texture) {
        JsonObject textures = new JsonObject();
        textures.addProperty("layer0", texture);
        return textures;
    }

    private static JsonObject shape(JsonObject old, ModItem item, String texture) {
        JsonObject model = new JsonObject();
        String parent = old == null || !old.has("parent") ? "" : ModRecipe.full(old.get("parent").getAsString());
        boolean flat = parent.startsWith("minecraft:item/");
        model.addProperty("parent", flat ? parent : item.held() ? "minecraft:item/handheld" : "minecraft:item/generated");
        if (flat && old.has("display")) model.add("display", old.get("display"));
        model.add("textures", layer0(texture));
        return model;
    }

    private static void rename(JsonElement in, String same, String ours, List<String> states) {
        if (in.isJsonArray()) for (JsonElement one : in.getAsJsonArray()) rename(one, same, ours, states);
        if (!in.isJsonObject()) return;
        JsonObject json = in.getAsJsonObject();
        for (String key : List.copyOf(json.keySet())) {
            JsonElement value = json.get(key);
            if (!key.equals("model") || !value.isJsonPrimitive()) {
                rename(value, same, ours, states);
                continue;
            }
            String name = ModRecipe.full(value.getAsString()), state = name.startsWith(same) ? name.substring(same.length()) : "";
            json.addProperty("model", ours + (states.contains(state) ? state : ""));
        }
    }
}
