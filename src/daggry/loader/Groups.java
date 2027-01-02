package daggry.loader;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.regex.Pattern;

final class Groups {
    private static final Pattern NOT_COPIED = Pattern.compile("minecraft:tags/items?/(repairs_.*|.*_tool_materials|beacon_payment_items|trim_materials|metal_nuggets|eggs|mushrooms|stone_crafting_materials)\\.json");

    static final Set<String> told = ConcurrentHashMap.newKeySet();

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

    static void ready() {
        try {
            Field has = Class.forName("daggry.api.Group").getDeclaredField("has");
            has.setAccessible(true);
            has.set(null, (BiPredicate<String, String>) Groups::item);
        } catch (ReflectiveOperationException broken) {
            throw new IllegalStateException(broken);
        }
    }

    private static boolean item(String group, String id) {
        if (early(group)) return false;
        var key = Bits.key(id);
        return in(BuiltInRegistries.ITEM, key == null ? null : BuiltInRegistries.ITEM.getOptional(key).orElse(null), group, "items");
    }

    private static boolean early(String group) {
        if (Live.current() != null || Side.now.screen() != null) return false;
        tell(group, "is(\"" + group + "\") only works while a world is open");
        return true;
    }

    static <T> boolean in(Registry<T> all, T one, String group, String what) {
        if (early(group)) return false;
        var key = Bits.key(group.substring(1));
        TagKey<T> tag = key == null ? null : TagKey.create(all.key(), key);
        Predicate<T> in = any -> tag != null && any != null && all.wrapAsHolder(any).is(tag);
        if (in.test(one)) return true;
        if (!told.contains(what + group) && all.stream().noneMatch(in)) tell(what + group, "no group of " + what + " called " + group.substring(1) + ", so is(\"" + group + "\") is never true");
        else told.add(what + group);
        return false;
    }

    static void tell(String about, String text) {
        if (!told.add(about)) return;
        Crash.Cause cause = Crash.find(new Throwable());
        Log.bad((cause == null ? "" : cause.place() + ": ") + text, null);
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
