package daggry.loader;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

final class Pack implements PackResources {
    final Map<Identifier, IoSupplier<InputStream>> files = new TreeMap<>();
    private static final Set<String> told = ConcurrentHashMap.newKeySet();
    private final PackType type;
    private final PackLocationInfo info = new PackLocationInfo("daggry", Component.literal("Daggry"), PackSource.BUILT_IN, Optional.empty());

    Pack(PackType type, List<PackResources> others) {
        this.type = type;
        for (LoadedMod mod : Mods.all) {
            if (type == PackType.CLIENT_RESOURCES) pictures(mod, others);
            else {
                recipes(mod, others);
                drops(mod);
            }
        }
        if (type == PackType.SERVER_DATA) {
            tools(others);
            groups(others);
            fuels();
            dyes(others);
        }
    }

    private JsonObject vanilla(List<PackResources> others, String path) {
        Identifier file = Identifier.tryParse(path);
        if (file != null) for (PackResources pack : others) {
            IoSupplier<InputStream> data = pack.getResource(type, file);
            if (data == null) continue;
            try (Reader reader = new InputStreamReader(data.get(), StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            } catch (IOException | RuntimeException error) {
                Log.bad("couldn't read " + path + " in " + pack.packId(), error);
            }
        }
        return null;
    }

    private void pictures(LoadedMod mod, List<PackResources> others) {
        if (mod.items.isEmpty() && mod.blocks.isEmpty() && mod.keys.isEmpty()) return;
        JsonObject names = new JsonObject();
        if (!mod.keys.isEmpty()) names.addProperty("key.category." + mod.id + ".keys", LoadedMod.title(mod.id));
        for (ModKey key : mod.keys) names.addProperty(key.label(), key.name);
        for (ModBlock block : mod.blocks) {
            String model = mod.id + ":block/" + block.path;
            JsonObject sides = new JsonObject();
            block.textures.forEach((side, file) -> {
                sides.addProperty(side, model + "/" + side);
                picture(block.id(), mod.id, "textures/block/" + block.path + "/" + side + ".png", file);
            });
            JsonObject json = new JsonObject();
            json.addProperty("parent", "minecraft:block/" + (sides.has("all") ? "cube_all" : "cube_bottom_top"));
            json.add("textures", sides);
            text(mod.id, "models/block/" + block.path + ".json", json.toString());
            text(mod.id, "blockstates/" + block.path + ".json", "{\"variants\":{\"\":{\"model\":\"" + model + "\"}}}");
            text(mod.id, "items/" + block.path + ".json", "{\"model\":{\"type\":\"minecraft:model\",\"model\":\"" + model + "\"}}");
            names.addProperty("block." + mod.id + "." + block.path, block.name);
        }
        Shapes shapes = new Shapes(path -> vanilla(others, path), true);
        for (ModItem item : mod.items) {
            shapes.item(item);
            names.addProperty("item." + mod.id + "." + item.path, item.name);
            if (ModItem.WORN.contains(item.kind())) worn(item, others);
        }
        shapes.files.forEach((path, json) -> text(mod.id, path + ".json", json.toString()));
        shapes.pictures.forEach((path, file) -> files.put(Identifier.fromNamespaceAndPath(mod.id, "textures/" + path + ".png"), IoSupplier.create(file)));
        text(mod.id, "lang/en_us.json", names.toString());
    }

    private void worn(ModItem item, List<PackResources> others) {
        String like = item.like().substring(10), made = like.substring(0, Math.max(0, like.lastIndexOf('_')));
        JsonObject look = vanilla(others, "equipment/" + (made.equals("golden") ? "gold" : made.equals("turtle") ? "turtle_scute" : made) + ".json");
        byte[] png = Pictures.worn(item);
        if (png != null) {
            String layer = item.kind().equals("leggings") ? "humanoid_leggings" : "humanoid";
            JsonObject picture = new JsonObject(), layers = new JsonObject(), old = look == null ? new JsonObject() : look.getAsJsonObject("layers");
            picture.addProperty("texture", item.id());
            layers.add(layer, list(picture));
            if (old.has("humanoid_baby")) layers.add("humanoid_baby", old.get("humanoid_baby"));
            look = new JsonObject();
            look.add("layers", layers);
            files.put(Identifier.fromNamespaceAndPath(item.mod.id, "textures/entity/equipment/" + layer + "/" + item.path + ".png"), () -> new ByteArrayInputStream(png));
        }
        if (look != null) text(item.mod.id, "equipment/" + item.path + ".json", look.toString());
    }

    private void groups(List<PackResources> others) {
        Groups groups = new Groups("tags/item");
        if (!groups.empty()) for (PackResources pack : others) for (String space : pack.getNamespaces(PackType.SERVER_DATA)) pack.listResources(PackType.SERVER_DATA, space, "tags/item", (file, data) -> {
            try (Reader reader = new InputStreamReader(data.get(), StandardCharsets.UTF_8)) {
                groups.read(file.toString(), JsonParser.parseReader(reader).getAsJsonObject());
            } catch (IOException | RuntimeException error) {
                Log.bad("couldn't read the tag " + file + " in " + pack.packId(), error);
            }
        });
        groups.files().forEach((file, json) -> text(file.substring(0, file.indexOf(':')), file.substring(file.indexOf(':') + 1), json));
    }

    private void fuels() {
        for (LoadedMod mod : Mods.all) {
            for (ModItem item : mod.items) fuel(item.id(), item.get("fuel"));
            for (ModBlock block : mod.blocks) fuel(block.id(), block.fuel);
        }
    }

    private void fuel(String id, Integer ticks) {
        if (ticks == null || ticks == 0) return;
        String[] name = id.split(":");
        text(name[0], "context_int_provider/fuel/" + name[1] + ".json", "{\"type\":\"minecraft:div\",\"left\":" + ticks + ",\"right\":{\"type\":\"minecraft:conditional\",\"condition\":\"minecraft:block/fast_cooking\","
            + "\"on_false\":\"minecraft:cooking/normal_burn_time_reduction_factor\",\"on_true\":\"minecraft:cooking/fast_burn_time_reduction_factor\"}}");
    }

    private void dyes(List<PackResources> others) {
        for (LoadedMod mod : Mods.all) for (ModItem item : mod.items) {
            if (item.like() == null || !item.like().startsWith("minecraft:leather_") || !ModItem.WORN.contains(item.kind())) continue;
            JsonObject recipe = vanilla(others, "recipe/" + item.like().substring(10) + "_dyed.json");
            if (recipe == null || !recipe.has("target")) continue;
            recipe.addProperty("target", item.id());
            recipe.getAsJsonObject("result").addProperty("id", item.id());
            text(mod.id, "recipe/dyed/" + item.path + ".json", recipe.toString());
        }
    }


    private void picture(String id, String mod, String path, Path file) {
        if (Files.isRegularFile(file)) files.put(Identifier.fromNamespaceAndPath(mod, path), IoSupplier.create(file));
        else Log.bad(id + " has no picture, looked for " + file, null);
    }

    private void drops(LoadedMod mod) {
        for (ModBlock block : mod.blocks) {
            JsonArray pools = new JsonArray();
            for (var drop : block.drops) {
                if (Items.exists(drop.item())) pools.add(pool(drop));
                else if (told.add(block.id() + drop.item())) Log.bad(block.id() + " can't drop " + drop.item() + ", no item called that", null);
            }
            if (pools.isEmpty()) pools.add(pool(new ModBlock.Drop(block.id(), 1)));
            JsonObject json = new JsonObject();
            json.addProperty("type", "minecraft:block");
            json.add("pools", pools);
            text(mod.id, "loot_table/blocks/" + block.path + ".json", json.toString());
        }
    }

    private static JsonObject pool(ModBlock.Drop drop) {
        JsonObject entry = new JsonObject();
        entry.addProperty("type", "minecraft:item");
        entry.addProperty("name", drop.item());
        if (drop.count() > 1) {
            JsonObject count = new JsonObject();
            count.addProperty("type", "minecraft:set_count");
            count.addProperty("count", drop.count());
            entry.add("modifier", list(count));
        }
        JsonObject condition = new JsonObject();
        condition.addProperty("type", "minecraft:survives_explosion");
        JsonObject pool = new JsonObject();
        pool.addProperty("rolls", 1);
        pool.add("condition", condition);
        pool.add("entries", list(entry));
        return pool;
    }

    private static JsonArray list(JsonObject one) {
        JsonArray all = new JsonArray();
        all.add(one);
        return all;
    }

    private void tools(List<PackResources> others) {
        if (Blocks.made.isEmpty()) return;
        List<String> tags = new ArrayList<>();
        for (String tool : ModBlock.TOOLS) tags.add("mineable/" + tool);
        for (String level : ModBlock.LEVELS) if (!level.equals("wood")) tags.add("needs_" + level + "_tool");
        for (String tag : tags) {
            Set<String> like = null;
            JsonArray in = new JsonArray();
            for (ModBlock block : Mods.all.stream().flatMap(mod -> mod.blocks.stream()).toList()) {
                boolean fits;
                if (block.tool != null) {
                    fits = tag.equals("mineable/" + block.tool) || tag.equals("needs_" + block.level + "_tool");
                } else if (block.like != null) {
                    if (like == null) blocksIn("minecraft:" + tag, others, like = new HashSet<>(), new HashSet<>());
                    fits = like.contains(block.like);
                } else {
                    fits = false;
                }
                if (fits) in.add(block.id());
            }
            if (in.isEmpty()) continue;
            JsonObject json = new JsonObject();
            json.add("values", in);
            text("minecraft", "tags/block/" + tag + ".json", json.toString());
        }
    }

    private static void blocksIn(String tag, List<PackResources> others, Set<String> found, Set<String> seen) {
        if (!seen.add(tag)) return;
        Identifier file = Identifier.parse(tag).withPath(path -> "tags/block/" + path + ".json");
        for (PackResources pack : others) {
            IoSupplier<InputStream> data = pack.getResource(PackType.SERVER_DATA, file);
            if (data == null) continue;
            try (Reader reader = new InputStreamReader(data.get(), StandardCharsets.UTF_8)) {
                for (JsonElement value : JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("values")) {
                    String id = ModRecipe.full(value.isJsonObject() ? value.getAsJsonObject().get("id").getAsString() : value.getAsString());
                    if (id.startsWith("#")) blocksIn(id.substring(1), others, found, seen);
                    else found.add(id);
                }
            } catch (IOException | RuntimeException error) {
                Log.bad("couldn't read the tag " + tag + " in " + pack.packId(), error);
            }
        }
    }

    private static String problem(ModRecipe recipe, List<PackResources> others) {
        if (!Items.exists(recipe.result)) return "no item called " + recipe.result;
        for (String item : recipe.ingredients()) {
            if (!item.startsWith("#")) {
                if (!Items.exists(item)) return "no item called " + item;
                continue;
            }
            Identifier tag = Identifier.tryParse(item.substring(1));
            Identifier file = tag == null ? null : tag.withPath("tags/item/" + tag.getPath() + ".json");
            if (file == null || others.stream().noneMatch(p -> p.getResource(PackType.SERVER_DATA, file) != null)) return "no tag called " + item;
        }
        return null;
    }

    private void recipes(LoadedMod mod, List<PackResources> others) {
        for (ModRecipe recipe : mod.recipes) {
            String problem = problem(recipe, others);
            if (problem != null) {
                if (!recipe.told) Log.bad(mod.id + ": skipped the recipe for " + recipe.result + ", " + problem, null);
                recipe.told = true;
                continue;
            }
            text(mod.id, "recipe/" + recipe.id + ".json", recipe.json().toString());
            text(mod.id, "advancement/recipes/" + recipe.id + ".json", recipe.unlock().toString());
        }
    }

    private void text(String mod, String path, String json) {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        files.put(Identifier.fromNamespaceAndPath(mod, path), () -> new ByteArrayInputStream(bytes));
    }

    @Override
    public IoSupplier<InputStream> getResource(PackType type, Identifier id) {
        return type == this.type ? files.get(id) : null;
    }

    @Override
    public void listResources(PackType type, String namespace, String folder, ResourceOutput out) {
        if (type != this.type) return;
        files.forEach((id, file) -> {
            if (id.getNamespace().equals(namespace) && id.getPath().startsWith(folder + "/")) out.accept(id, file);
        });
    }

    @Override
    public Set<String> getNamespaces(PackType type) {
        return type == this.type ? files.keySet().stream().map(Identifier::getNamespace).collect(Collectors.toSet()) : Set.of();
    }

    @Override
    public PackLocationInfo location() {
        return info;
    }

    @Override
    public IoSupplier<InputStream> getRootResource(String... path) {
        return null;
    }

    @Override
    public <T> T getMetadataSection(MetadataSectionType<T> type) {
        return null;
    }

    @Override
    public void close() {}
}
