package daggry.loader;

import daggry.api.Recipe;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

final class ModRecipe implements Recipe {
    final LoadedMod mod;
    final String id;
    final String result;
    final String kind;
    private final StackTraceElement[] line = new Throwable().getStackTrace();
    volatile boolean told;
    final int count;
    private final List<String> loose = new ArrayList<>();
    private final Map<Character, String> letters = new TreeMap<>();
    private String[] rows;

    ModRecipe(LoadedMod mod, String id, String result, int count, String kind) {
        if (count < 1 || count > 99) throw new IllegalArgumentException("a recipe can make 1 to 99, not " + count);
        this.mod = mod;
        this.id = id;
        this.result = full(result);
        this.count = count;
        this.kind = kind;
    }

    static String full(String item) {
        Objects.requireNonNull(item, "got null instead of a name like \"stone\"");
        if (item.contains(":")) return item;
        int tag = 0;
        while (tag < item.length() && item.charAt(tag) == '#') tag++;
        return item.substring(0, tag) + "minecraft:" + item.substring(tag);
    }

    @Override
    public Recipe from(String item, int count) {
        mod.onlyWhileLoading("change recipes");
        if (count < 1) throw new IllegalArgumentException("can't use " + count + " of " + item);
        for (int i = 0; i < count; i++) loose.add(full(item));
        return this;
    }

    @Override
    public Recipe shape(String... rows) {
        mod.onlyWhileLoading("change recipes");
        this.rows = rows.clone();
        return this;
    }

    @Override
    public Recipe with(char letter, String item) {
        mod.onlyWhileLoading("change recipes");
        letters.put(letter, full(item));
        return this;
    }

    void check() {
        try {
            look();
        } catch (IllegalArgumentException error) {
            error.setStackTrace(line);
            throw error;
        }
    }

    private void look() {
        String name = "recipe for " + result;
        for (ModItem item : mod.items)
            if (count > 1 && item.id().equals(result) && (item.has("like") || item.has("durability")) && !item.stacks()) throw new IllegalArgumentException(name + " makes " + count + ", but it can't stack");
        if (kind.equals("smithing_transform")) {
            if (rows != null || !letters.isEmpty()) throw new IllegalArgumentException(name + " is for the smithing table, use from() twice instead of shape()");
            if (loose.size() != 2) throw new IllegalArgumentException(name + " needs from() twice, first what gets upgraded and then what it costs");
            return;
        }
        if (kind.equals("stonecutting")) {
            if (rows != null || !letters.isEmpty() || loose.size() != 1) throw new IllegalArgumentException(name + " is for the stonecutter, it needs from() once and no shape()");
            return;
        }
        if (rows == null) {
            if (!letters.isEmpty()) throw new IllegalArgumentException(name + " uses with() but has no shape()");
            if (loose.isEmpty()) throw new IllegalArgumentException(name + " has no ingredients");
            if (loose.size() > 9) throw new IllegalArgumentException(name + " has " + loose.size() + " ingredients, 9 is the most that fits");
            return;
        }
        if (!loose.isEmpty()) throw new IllegalArgumentException(name + " can't use both shape() and from()");
        if (rows.length < 1 || rows.length > 3) throw new IllegalArgumentException(name + " needs 1 to 3 rows");
        Set<Character> used = new LinkedHashSet<>();
        for (String row : rows) {
            if (row.isEmpty() || row.length() > 3 || row.length() != rows[0].length())
                throw new IllegalArgumentException(name + " needs rows that are 1 to 3 wide and all the same length");
            for (char c : row.toCharArray()) if (c != ' ') used.add(c);
        }
        if (used.isEmpty()) throw new IllegalArgumentException(name + " has an empty shape");
        for (char c : used) if (!letters.containsKey(c)) throw new IllegalArgumentException(name + " doesn't say what '" + c + "' is");
        for (char c : letters.keySet()) if (!used.contains(c)) throw new IllegalArgumentException(name + " never uses '" + c + "'");
    }

    Set<String> ingredients() {
        return new LinkedHashSet<>(rows == null ? loose : letters.values());
    }

    JsonObject json() {
        JsonObject json = new JsonObject();
        json.addProperty("type", !kind.equals("crafting") ? "minecraft:" + kind : rows == null ? "minecraft:crafting_shapeless" : "minecraft:crafting_shaped");
        if (kind.equals("smithing_transform")) {
            json.addProperty("base", loose.get(0));
            json.addProperty("addition", loose.get(1));
        } else if (!kind.equals("crafting")) {
            json.addProperty("ingredient", loose.get(0));
            if (!kind.equals("stonecutting")) {
                json.addProperty("cookingtime", kind.equals("campfire_cooking") ? 600 : 200);
                json.addProperty("experience", 0.1);
            }
        } else if (rows == null) {
            JsonArray all = new JsonArray();
            loose.forEach(all::add);
            json.add("ingredients", all);
        } else {
            JsonArray pattern = new JsonArray();
            for (String row : rows) pattern.add(row);
            JsonObject key = new JsonObject();
            letters.forEach((letter, item) -> key.addProperty(letter.toString(), item));
            json.add("pattern", pattern);
            json.add("key", key);
        }
        JsonObject made = new JsonObject();
        made.addProperty("id", result);
        made.addProperty("count", count);
        json.add("result", made);
        return json;
    }

    JsonObject unlock() {
        JsonObject criteria = new JsonObject();
        JsonArray any = new JsonArray();
        String me = mod.id + ":" + id;
        JsonObject known = new JsonObject();
        known.addProperty("recipes", me);
        criteria.add("known", trigger("minecraft:recipe_unlocked", known));
        any.add("known");
        int n = 0;
        for (String item : ingredients()) {
            JsonObject match = new JsonObject();
            match.addProperty("items", item);
            JsonArray items = new JsonArray();
            items.add(match);
            JsonObject has = new JsonObject();
            has.add("items", items);
            String name = "has_" + n++;
            criteria.add(name, trigger("minecraft:inventory_changed", has));
            any.add(name);
        }
        JsonArray requirements = new JsonArray();
        requirements.add(any);
        JsonArray recipes = new JsonArray();
        recipes.add(me);
        JsonObject rewards = new JsonObject();
        rewards.add("recipes", recipes);
        JsonObject json = new JsonObject();
        json.addProperty("parent", "minecraft:recipes/root");
        json.add("criteria", criteria);
        json.add("requirements", requirements);
        json.add("rewards", rewards);
        return json;
    }

    private static JsonObject trigger(String type, JsonObject conditions) {
        JsonObject json = new JsonObject();
        json.addProperty("trigger", type);
        json.add("conditions", conditions);
        return json;
    }
}
