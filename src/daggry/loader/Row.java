package daggry.loader;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

record Row<T>(String name, boolean needed, Registry<T> all, List<T> made, Function<T, String> kind) {
    private String id(T one) {
        return all.getKey(one).toString();
    }

    private List<T> sorted() {
        return Hello.sorted(made, all::getId);
    }

    static Row<?> named(String name) {
        for (Row<?> row : Bits.rows()) if (row.name.equals(name)) return row;
        return null;
    }

    static boolean any() {
        return Bits.rows().stream().anyMatch(row -> row.needed && !row.made.isEmpty());
    }

    static JsonObject question() {
        JsonObject all = new JsonObject();
        for (Row<?> row : Bits.rows()) if (!row.made.isEmpty()) all.add(row.name, row.ask());
        return all;
    }

    private JsonObject ask() {
        JsonObject one = new JsonObject();
        JsonArray names = new JsonArray(), kinds = new JsonArray();
        List<T> sorted = sorted();
        for (T each : sorted) {
            names.add(id(each));
            kinds.add(kind.apply(each));
        }
        one.addProperty("first", Hello.first(sorted, all::getId));
        one.addProperty("needed", needed);
        one.add("names", names);
        one.add("kinds", kinds);
        return one;
    }

    static JsonArray known() {
        JsonArray names = new JsonArray();
        for (Row<?> row : Bits.rows()) names.add(row.name);
        return names;
    }

    static boolean fits(JsonObject answer) {
        Set<String> known = new HashSet<>();
        if (answer.has("rows")) for (JsonElement name : answer.getAsJsonArray("rows")) known.add(name.getAsString());
        return Bits.rows().stream().allMatch(row -> !row.needed || row.made.isEmpty() || known.contains(row.name));
    }

    record Wanted(int first, boolean needed, Map<String, String> kinds, List<String> names) {
        static Wanted read(JsonObject from) {
            List<String> names = new ArrayList<>();
            Map<String, String> kinds = new HashMap<>();
            JsonArray ids = from.getAsJsonArray("names"), like = from.getAsJsonArray("kinds");
            if (ids.size() != like.size()) throw new IllegalStateException("names don't add up");
            for (int i = 0; i < ids.size(); i++) {
                names.add(ids.get(i).getAsString());
                if (kinds.put(names.get(i), like.get(i).getAsString()) != null) throw new IllegalStateException("the same name twice");
            }
            return new Wanted(from.get("first").getAsInt(), from.get("needed").getAsBoolean(), kinds, names);
        }
    }

    private Map<String, T> byName() {
        Map<String, T> byName = new HashMap<>();
        for (T one : made) byName.put(id(one), one);
        return byName;
    }

    Set<String> missing(Wanted wanted) {
        Map<String, T> ours = byName();
        Set<String> missing = new HashSet<>();
        wanted.kinds.forEach((name, kind) -> {
            T one = ours.get(name);
            if (one == null || !this.kind.apply(one).equals(kind)) missing.add(name);
        });
        return missing;
    }

    boolean numbers(Wanted wanted) {
        return !needed || wanted.names.isEmpty() || same(wanted);
    }

    private boolean same(Wanted wanted) {
        return wanted.first >= 0 && wanted.first == Hello.first(sorted(), all::getId);
    }

    void number(Wanted wanted) {
        if (!same(wanted) || !missing(wanted).isEmpty()) return;
        Map<String, T> ours = byName();
        List<T> order = new ArrayList<>();
        for (String name : wanted.names) order.add(ours.get(name));
        for (T one : sorted()) if (!wanted.kinds.containsKey(id(one))) order.add(one);
        int id = wanted.first;
        for (T one : order) Bits.number(all, one, (Holder.Reference<T>) all.wrapAsHolder(one), id++);
    }
}
