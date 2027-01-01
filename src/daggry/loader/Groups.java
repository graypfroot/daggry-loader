package daggry.loader;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

final class Groups {
    private static final Pattern NOT_COPIED = Pattern.compile("minecraft:tags/items?/(repairs_.*|.*_tool_materials|beacon_payment_items|trim_materials|metal_nuggets|eggs|mushrooms|stone_crafting_materials)\\.json");

    private final Map<String, List<String>> alike = new TreeMap<>();
    private final Map<String, Set<String>> in = new TreeMap<>();

    Groups(String folder) {
        for (LoadedMod mod : Mods.all) for (ModItem item : mod.items) {
            Item real = Bits.item(item.id());
            if (Items.behind(real) != real) alike.computeIfAbsent(item.like(), id -> new ArrayList<>()).add(item.id());
            if (item.breaks() && folder.equals("tags/item")) add("minecraft:" + folder + "/enchantable/durability.json", List.of(item.id()));
        }
    }

    boolean empty() {
        return alike.isEmpty();
    }

    void read(String file, JsonObject tag) {
        if (NOT_COPIED.matcher(file).matches()) return;
        for (JsonElement value : tag.getAsJsonArray("values")) {
            List<String> ours = alike.get(ModRecipe.full(value.isJsonObject() ? value.getAsJsonObject().get("id").getAsString() : value.getAsString()));
            if (ours != null) add(file, ours);
        }
    }

    private void add(String file, List<String> ids) {
        in.computeIfAbsent(file, f -> new TreeSet<>()).addAll(ids);
    }

    Map<String, String> files() {
        Map<String, String> files = new TreeMap<>();
        in.forEach((file, ids) -> {
            JsonArray values = new JsonArray();
            for (String id : ids) {
                JsonObject one = new JsonObject();
                one.addProperty("id", id);
                one.addProperty("required", false);
                values.add(one);
            }
            JsonObject json = new JsonObject();
            json.add("values", values);
            files.put(file, json.toString());
        });
        return files;
    }
}
