package daggry.loader;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.util.List;

final class Loot {
    static final JsonElement NAMED = new JsonPrimitive("minecraft:tool/can_silk_touch");
    private static final int RIPE = 7;

    private final JsonElement silk;
    private final boolean now;

    Loot(JsonElement silk) {
        this.silk = silk;
        this.now = silk == NAMED;
    }

    static JsonElement silk(String predicate) {
        return JsonParser.parseString("{\"condition\":\"minecraft:match_tool\",\"predicate\":" + predicate + "}");
    }

    JsonObject table(ModBlock block, List<ModBlock.Drop> drops) {
        String id = block.id(), shape = block.shape(), slab = shape.equals("slab") ? id : null;
        boolean fortune = block.has("fortune");
        JsonArray pools = new JsonArray();
        JsonObject whole = Kinds.TALL.contains(shape) ? state(id, "half", "lower") : null;
        if (shape.equals("crop")) {
            JsonObject ripe = state(id, "age", "" + RIPE), more = item(id, null);
            put(more, "function", bonus());
            pools.add(pool(item(id, null), null));
            pools.add(pool(more, ripe));
            for (var drop : drops) pools.add(pool(item(drop, null, false), ripe));
        } else if (block.has("silkTouch")) {
            JsonObject itself = item(id, slab);
            put(itself, "condition", silk);
            if (drops.isEmpty()) pools.add(pool(itself, whole));
            for (int i = 0; i < drops.size(); i++) {
                JsonObject other = itself;
                if (i > 0) put(other = typed("type", "empty"), "condition", silk);
                JsonArray children = new JsonArray();
                children.add(other);
                children.add(item(drops.get(i), slab, fortune));
                JsonObject either = typed("type", "alternatives");
                either.add("children", children);
                pools.add(pool(either, whole));
            }
        } else {
            for (var drop : drops) pools.add(pool(item(drop, slab, fortune), whole));
            if (drops.isEmpty()) pools.add(pool(item(id, slab), whole));
        }
        JsonObject json = typed("type", "block");
        json.add("pools", pools);
        return json;
    }

    private JsonObject item(String item, String slab) {
        return item(new ModBlock.Drop(item, 1, 1), slab, false);
    }

    private JsonObject item(ModBlock.Drop drop, String slab, boolean fortune) {
        JsonObject entry = typed("type", "item");
        entry.addProperty("name", drop.item());
        if (drop.most() > 1 || drop.least() < 1) put(entry, "function", count(drop.least(), drop.most()));
        if (slab != null) {
            JsonObject both = count(drop.least() * 2, drop.most() * 2);
            put(both, "condition", state(slab, "type", "double"));
            put(entry, "function", both);
        }
        if (fortune) {
            JsonObject more = typed("function", "apply_bonus");
            more.addProperty("enchantment", "minecraft:fortune");
            more.addProperty("formula", "minecraft:ore_drops");
            put(entry, "function", more);
        }
        return entry;
    }

    private JsonObject count(int least, int most) {
        JsonObject json = typed("function", "set_count");
        if (least == most) json.addProperty("count", most);
        else {
            JsonObject range = new JsonObject();
            range.addProperty("type", "minecraft:uniform");
            range.addProperty("min", least);
            range.addProperty("max", most);
            json.add("count", range);
        }
        return json;
    }

    private JsonObject bonus() {
        JsonObject json = typed("function", "apply_bonus"), numbers = new JsonObject();
        json.addProperty("enchantment", "minecraft:fortune");
        json.addProperty("formula", "minecraft:binomial_with_bonus_count");
        numbers.addProperty("extra", 2);
        numbers.addProperty("probability", 0.5714286);
        json.add("parameters", numbers);
        return json;
    }

    private JsonObject pool(JsonObject entry, JsonElement when) {
        JsonObject pool = new JsonObject();
        JsonArray entries = new JsonArray();
        entries.add(entry);
        pool.addProperty("rolls", 1);
        pool.add("entries", entries);
        put(pool, "condition", typed("condition", "survives_explosion"));
        if (when != null) put(pool, "condition", when);
        return pool;
    }

    private JsonObject state(String block, String property, String value) {
        JsonObject json = typed("condition", now ? "match_block" : "block_state_property"), state = new JsonObject();
        json.addProperty(now ? "blocks" : "block", block);
        state.addProperty(property, value);
        json.add(now ? "state" : "properties", state);
        return json;
    }

    private JsonObject typed(String kind, String type) {
        JsonObject json = new JsonObject();
        json.addProperty(now ? "type" : kind, "minecraft:" + type);
        return json;
    }

    private void put(JsonObject to, String kind, JsonElement one) {
        String name = !now ? kind + "s" : kind.equals("function") ? "modifier" : kind;
        if (now && kind.equals("condition")) {
            JsonElement before = to.get(name);
            if (before != null) {
                JsonObject both = typed(kind, "all_of");
                JsonArray terms = new JsonArray();
                terms.add(before);
                terms.add(one);
                both.add("terms", terms);
                one = both;
            }
            to.add(name, one);
            return;
        }
        if (!to.has(name)) to.add(name, new JsonArray());
        to.getAsJsonArray(name).add(one);
    }
}
