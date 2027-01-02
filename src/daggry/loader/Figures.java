package daggry.loader;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Function;

import static java.util.Map.entry;

final class Figures {
    private record Look(String value, String folder, Map<String, String> pictures) {}

    private record Kind(String like, String item) {}

    private static final Map<String, Kind> KINDS = Map.ofEntries(
        entry("cube", new Kind(null, "")),
        entry("pillar", new Kind("oak_log", "")),
        entry("slab", new Kind("smooth_stone_slab", "")),
        entry("stairs", new Kind("oak_stairs", "")),
        entry("wall", new Kind("cobblestone_wall", "_inventory")),
        entry("fence", new Kind("oak_fence", "_inventory")),
        entry("fence_gate", new Kind("oak_fence_gate", "")),
        entry("door", new Kind("oak_door", null)),
        entry("trapdoor", new Kind("spruce_trapdoor", "_bottom")),
        entry("pane", new Kind("glass_pane", null)),
        entry("carpet", new Kind("white_carpet", "")),
        entry("button", new Kind("oak_button", "_inventory")),
        entry("pressure_plate", new Kind("oak_pressure_plate", "")),
        entry("plant", new Kind("poppy", null)),
        entry("tall_plant", new Kind("rose_bush", null)),
        entry("crop", new Kind("nether_wart_stage0", null)),
        entry("ladder", new Kind("ladder", null)),
        entry("torch", new Kind("torch", null)));

    private static final Set<String> FLAT = Set.of("carpet", "pressure_plate", "trapdoor");
    private static final Set<String> OWN = Set.of("door", "trapdoor", "ladder", "torch", "plant", "tall_plant", "crop");
    private static final int AGES = 8;
    private static final String TORCH = "[{'from':[7,0,7],'to':[9,10,9],'faces':{'down':{'uv':[7,13,9,15]},'up':{'uv':[7,6,9,8]}}},"
        + "{'from':[7,0,0],'to':[9,16,16],'faces':{'west':{'uv':[0,0,16,16]},'east':{'uv':[0,0,16,16]}}},"
        + "{'from':[0,0,7],'to':[16,16,9],'faces':{'north':{'uv':[0,0,16,16]},'south':{'uv':[0,0,16,16]}}}]";

    final Map<String, JsonObject> files = new TreeMap<>();
    final Map<String, Path> pictures = new TreeMap<>();
    final Map<ModBlock, Picture> seen = new HashMap<>();
    final Set<ModBlock> borrowed = new HashSet<>();
    private final Function<String, JsonObject> vanilla;
    private final boolean definitions;
    private final Set<String> tall = new HashSet<>(), told = new HashSet<>();

    Figures(Function<String, JsonObject> vanilla, boolean definitions) {
        this.vanilla = vanilla;
        this.definitions = definitions;
    }

    private void tell(String problem) {
        if (told.add(problem)) Log.bad(problem, null);
    }

    private void picture(ModBlock block, String path, Path file) {
        Shapes.check(block.id(), file, this::tell);
        pictures.put(path, file);
    }

    void block(ModBlock block) {
        String shape = block.shape(), me = block.mod.id + ":", path = block.path;
        Kind kind = KINDS.get(shape);
        List<Look> looks = looks(block);
        String property = looks.size() == 1 ? null : shape.equals("crop") ? "age" : "state";
        JsonObject states = new JsonObject();
        for (Look look : looks) {
            JsonObject one = states(shape, kind.like, block.front());
            Set<String> parts = new TreeSet<>();
            rename(one, "minecraft:block/" + kind.like, me + look.folder, parts);
            if (kind.item != null) parts.add(kind.item);
            for (String part : parts) files.put("models/" + look.folder + name(part), model(shape, kind.like, part, look.pictures, block.front()));
            if (property != null) only(one, property, look.value);
            one.entrySet().forEach(e -> {
                if (!states.has(e.getKey())) states.add(e.getKey(), e.getValue());
                else if (e.getValue().isJsonArray()) states.getAsJsonArray(e.getKey()).addAll(e.getValue().getAsJsonArray());
                else e.getValue().getAsJsonObject().entrySet().forEach(v -> states.getAsJsonObject(e.getKey()).add(v.getKey(), v.getValue()));
            });
        }
        files.put("blockstates/" + path, states);

        Path icon = block.icon();
        boolean flat = icon != null || kind.item == null;
        String shown = flat ? me + "item/" + path : me + looks.get(0).folder + name(kind.item);
        if (icon != null) picture(block, "item/" + path, icon);
        if (flat) files.put("models/item/" + path, flat(shape, looks, icon == null ? null : shown));
        else if (!definitions) files.put("models/item/" + path, with("parent", shown));
        if (definitions) files.put("items/" + path, parse("{'model':{'type':'minecraft:model','model':'" + shown + "'}}"));
    }

    private List<Look> looks(ModBlock block) {
        String folder = "block/" + block.path + "/";
        List<Look> all = new ArrayList<>();
        List<Path> stages = block.shape().equals("crop") ? block.stages() : List.of();
        if (!stages.isEmpty()) {
            for (int age = 0; age < AGES; age++) {
                int stage = age * (stages.size() - 1) / (AGES - 1);
                all.add(new Look("" + age, folder + stage + "/", drawn(block, folder + stage + "/", Map.of("all", stages.get(stage)))));
            }
            return all;
        }
        if (block.shape().equals("crop")) tell(block.id() + " has no pictures for how it grows, looked for " + ModBlock.named(block.textures.values().iterator().next(), "0"));
        if (block.states().isEmpty()) return List.of(new Look(null, folder, drawn(block, folder, block.pictures())));
        for (String state : block.states()) {
            if (block.plain(state)) tell(block.id() + " looks the same when it's " + state + ", there's no " + block.wanted(state));
            all.add(new Look(state, folder + state + "/", drawn(block, folder + state + "/", block.pictures(state))));
        }
        return all;
    }

    private Map<String, String> drawn(ModBlock block, String folder, Map<String, Path> files) {
        Map<String, String> made = new LinkedHashMap<>();
        boolean tall = Kinds.TALL.contains(block.shape()), all = true;
        for (var one : files.entrySet()) {
            Path file = one.getValue();
            if (!Files.isRegularFile(file)) {
                all = false;
                continue;
            }
            Picture picture = Picture.read(file);
            seen.merge(block, picture, (a, b) -> new Picture(false, a.holes() || b.holes(), a.glassy() || b.glassy()));
            picture(block, folder + one.getKey(), file);
            made.put(one.getKey(), block.mod.id + ":" + folder + one.getKey());
            if (!tall) continue;
            if (picture.tall()) this.tall.add(made.get(one.getKey()));
            else if (!block.borrows()) tell(block.id() + " looks odd, " + file + " should be twice as high as wide, like 16x32");
        }
        Path own = block.textures.values().iterator().next();
        if (all) {
            if (block.borrows() && OWN.contains(block.shape())) tell(block.id() + " has no picture, looked for " + own + ". it looks like " + block.get("like") + " for now");
            return made;
        }
        String like = block.like();
        Map<String, String> other = like == null ? Map.of() : borrow(vanilla, like.substring(like.indexOf(':') + 1));
        if (!other.isEmpty()) borrowed.add(block);
        if (!block.borrows()) for (Path file : files.values()) if (!Files.isRegularFile(file)) tell(block.id() + " has no picture, looked for " + file + (other.isEmpty() ? "" : ". it looks like " + like.substring(10) + " for now"));
        if (other.isEmpty()) for (String side : files.keySet()) made.putIfAbsent(side, block.mod.id + ":" + folder + side);
        else if (made.isEmpty()) made.putAll(other);
        else for (String side : files.keySet()) {
            if (made.containsKey(side)) continue;
            if (side.equals("all")) other.forEach(made::putIfAbsent);
            else made.put(side, pick(other, side));
        }
        return made;
    }

    private JsonObject states(String shape, String like, boolean front) {
        String me = "'model':'minecraft:block/" + like + "'";
        if (front) return parse("{'variants':{'facing=north':{" + me + "},'facing=east':{" + me + ",'y':90},'facing=south':{" + me + ",'y':180},'facing=west':{" + me + ",'y':270}}}");
        if (shape.equals("torch")) {
            JsonObject wall = vanilla.apply("blockstates/wall_torch.json"), all = wall.getAsJsonObject("variants");
            for (String key : all.keySet()) all.getAsJsonObject(key).addProperty("model", "minecraft:block/torch_wall");
            all.add("facing=up", parse("{" + me + "}"));
            return wall;
        }
        JsonObject found = like == null ? null : vanilla.apply("blockstates/" + like + ".json");
        return found != null ? found : parse("{'variants':{'':{" + me + "}}}");
    }

    private JsonObject model(String shape, String like, String part, Map<String, String> pictures, boolean front) {
        if (shape.equals("cube")) return cube(pictures, front);
        JsonObject made, textures = new JsonObject();
        if (shape.equals("torch")) {
            made = with("parent", "minecraft:block/template_torch" + part);
            textures.addProperty("torch", pick(pictures, "side"));
            made.add("elements", torch(!part.isEmpty()));
        } else {
            JsonObject old = vanilla.apply("models/block/" + like + part + ".json");
            String parent = old.has("elements") ? "minecraft:block/" + like + part : full(old.get("parent").getAsString());
            made = with("parent", parent);
            for (String key : old.getAsJsonObject("textures").keySet()) textures.addProperty(key, pick(pictures, switch (key) {
                case "top", "end", "edge" -> "top";
                case "bottom" -> "bottom";
                case "cross" -> part.equals("_top") ? "top" : part.equals("_bottom") ? "bottom" : "side";
                default -> FLAT.contains(shape) ? "top" : "side";
            }));
            if (parent.contains("cube_column")) textures.addProperty("down", pick(pictures, "bottom"));
            if (tall(shape, pictures)) {
                int from = part.startsWith("_top") ? 0 : 8;
                made.add("elements", faces(parent, face -> {
                    JsonArray uv = face.getAsJsonArray("uv");
                    for (int i = 1; i < 4; i += 2) uv.set(i, number(from + uv.get(i).getAsDouble() / 2));
                }));
            }
            if (shape.equals("pane") && textures.has("edge") && !pictures.containsKey("top")) {
                made.add("elements", faces(parent, face -> {
                    if (!face.get("texture").getAsString().equals("#edge")) return;
                    JsonArray uv = face.getAsJsonArray("uv");
                    for (int i = 0; i < 4; i += 2) uv.set(i, number((uv.get(i).getAsDouble() - 7) / 2));
                }));
            }
        }
        made.add("textures", textures);
        return made;
    }

    private static JsonObject cube(Map<String, String> pictures, boolean front) {
        boolean same = pictures.containsKey("all");
        JsonObject made = with("parent", "minecraft:block/" + (front ? "orientable_with_bottom" : same ? "cube_all" : "cube_bottom_top")), textures = new JsonObject();
        for (String slot : front ? List.of("front", "side", "top", "bottom") : same ? List.of("all") : List.of("top", "side", "bottom")) textures.addProperty(slot, pick(pictures, slot));
        made.add("textures", textures);
        return made;
    }

    private JsonObject flat(String shape, List<Look> looks, String icon) {
        Map<String, String> pictures = looks.get(shape.equals("crop") ? looks.size() - 1 : 0).pictures;
        boolean half = tall(shape, pictures);
        JsonObject made = new JsonObject(), textures = new JsonObject();
        if (icon != null || !half && !shape.equals("door")) {
            made.addProperty("parent", "minecraft:item/generated");
            textures.addProperty("layer0", icon != null ? icon : pick(pictures, "side"));
        } else {
            made.addProperty("gui_light", "front");
            made.add("display", vanilla.apply("models/item/generated.json").get("display"));
            made.add("elements", parse("{'all':[" + sheet("top", 8, 0, half ? 8 : 16) + "," + sheet("bottom", 0, half ? 8 : 0, 16) + "]}").get("all"));
            for (String slot : List.of("top", "bottom")) textures.addProperty(slot, pick(pictures, slot));
            textures.addProperty("particle", "#top");
        }
        made.add("textures", textures);
        return made;
    }

    private static String sheet(String slot, int y, int from, int to) {
        String look = ",'texture':'#" + slot + "'}", rows = "," + from + ",";
        double row = (to - from) / 16.0;
        return "{'from':[4," + y + ",7.5],'to':[12," + (y + 8) + ",8.5],'faces':{'south':{'uv':[0" + rows + "16," + to + "]" + look + ",'north':{'uv':[16" + rows + "0," + to + "]" + look
            + ",'west':{'uv':[0" + rows + "1," + to + "]" + look + ",'east':{'uv':[15" + rows + "16," + to + "]" + look
            + (y > 0 ? ",'up':{'uv':[0" + rows + "16," + (from + row) + "]" + look : ",'down':{'uv':[0," + (to - row) + ",16," + to + "]" + look) + "}}";
    }

    private static JsonArray torch(boolean wall) {
        JsonArray all = parse("{'all':" + TORCH + "}").getAsJsonArray("all");
        for (JsonElement one : all) {
            JsonObject box = one.getAsJsonObject();
            box.addProperty("shade", false);
            box.addProperty("shade_direction_override", "up");
            for (var face : box.getAsJsonObject("faces").entrySet()) face.getValue().getAsJsonObject().addProperty("texture", "#torch");
            if (!wall) continue;
            box.add("rotation", parse("{'origin':[0,3.5,8],'axis':'z','angle':-22.5}"));
            for (String corner : List.of("from", "to")) {
                JsonArray at = box.getAsJsonArray(corner);
                at.set(0, number(at.get(0).getAsDouble() - 8));
                at.set(1, number(at.get(1).getAsDouble() + 3.5));
            }
        }
        return all;
    }

    private JsonArray faces(String parent, Consumer<JsonObject> change) {
        JsonArray all = vanilla.apply("models/" + parent.substring(10) + ".json").getAsJsonArray("elements");
        for (JsonElement box : all) for (var face : box.getAsJsonObject().getAsJsonObject("faces").entrySet()) change.accept(face.getValue().getAsJsonObject());
        return all;
    }

    private static void only(JsonObject states, String property, String value) {
        if (states.has("multipart")) for (JsonElement one : states.getAsJsonArray("multipart")) {
            JsonObject part = one.getAsJsonObject();
            if (!part.has("when")) part.add("when", new JsonObject());
            part.getAsJsonObject("when").addProperty(property, value);
        }
        JsonObject old = states.getAsJsonObject("variants"), made = new JsonObject();
        if (old == null) return;
        for (String key : old.keySet()) made.add((key.isEmpty() ? "" : key + ",") + property + "=" + value, old.get(key));
        states.add("variants", made);
    }

    private static void rename(JsonElement in, String same, String ours, Set<String> parts) {
        if (in.isJsonArray()) for (JsonElement one : in.getAsJsonArray()) rename(one, same, ours, parts);
        if (!in.isJsonObject()) return;
        for (var entry : in.getAsJsonObject().entrySet()) {
            if (!entry.getKey().equals("model")) {
                rename(entry.getValue(), same, ours, parts);
                continue;
            }
            String part = full(entry.getValue().getAsString()).substring(same.length());
            parts.add(part);
            entry.setValue(new JsonPrimitive(ours + name(part)));
        }
    }

    private static Map<String, String> borrow(Function<String, JsonObject> vanilla, String like) {
        Map<String, String> pictures = new TreeMap<>();
        JsonObject found = vanilla.apply("blockstates/" + like + ".json");
        for (String model = found == null ? null : first(found); model != null; ) {
            JsonObject json = vanilla.apply("models/" + full(model).substring(10) + ".json");
            if (json == null) break;
            if (json.has("textures")) for (var entry : json.getAsJsonObject("textures").entrySet()) {
                JsonElement value = entry.getValue().isJsonObject() ? entry.getValue().getAsJsonObject().get("sprite") : entry.getValue();
                if (!value.getAsString().startsWith("#")) pictures.putIfAbsent(entry.getKey(), full(value.getAsString()));
            }
            model = json.has("parent") ? json.get("parent").getAsString() : null;
        }
        if (pictures.containsKey("all")) return Map.of("all", pictures.get("all"));
        String end = pictures.getOrDefault("end", pictures.get("up")), side = pictures.getOrDefault("side", pictures.getOrDefault("south", pictures.get("bottom"))), top = pictures.getOrDefault("top", end);
        if (side != null && top != null) {
            Map<String, String> made = new TreeMap<>(Map.of("top", top, "side", side, "bottom", pictures.getOrDefault("bottom", pictures.getOrDefault("down", end == null ? top : end))));
            return made;
        }
        String one = pictures.getOrDefault("particle", pictures.isEmpty() ? null : pictures.values().iterator().next());
        return one == null ? Map.of() : Map.of("all", one);
    }

    private static String first(JsonElement in) {
        if (in.isJsonObject() && in.getAsJsonObject().has("model")) return in.getAsJsonObject().get("model").getAsString();
        Iterable<JsonElement> all = in.isJsonArray() ? in.getAsJsonArray() : in.isJsonObject() ? in.getAsJsonObject().asMap().values() : List.of();
        for (JsonElement one : all) {
            String model = first(one);
            if (model != null) return model;
        }
        return null;
    }

    private static String pick(Map<String, String> pictures, String slot) {
        for (String one : slot.equals("bottom") ? List.of("bottom", "all", "top") : List.of(slot, "all", "side")) if (pictures.containsKey(one)) return pictures.get(one);
        return pictures.values().iterator().next();
    }

    private boolean tall(String shape, Map<String, String> pictures) {
        String all = pictures.get("all");
        return Kinds.TALL.contains(shape) && all != null && tall.contains(all);
    }

    private static String name(String part) {
        return part.isEmpty() ? "block" : part.substring(1);
    }

    private static JsonElement number(double value) {
        return new JsonPrimitive(value);
    }

    private static JsonObject with(String key, String value) {
        JsonObject made = new JsonObject();
        made.addProperty(key, value);
        return made;
    }

    private static JsonObject parse(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static String full(String id) {
        return id.contains(":") ? id : "minecraft:" + id;
    }
}
