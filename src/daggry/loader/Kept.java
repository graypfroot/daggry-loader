package daggry.loader;

import daggry.api.Data;
import daggry.api.Place;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Set;
import java.util.TreeSet;

abstract class Kept implements Data {
    private static final Gson JSON = new Gson();

    abstract JsonObject values(boolean make);

    abstract void changed();

    private void put(String name, JsonElement value) {
        synchronized (Saves.class) {
            values(true).add(name, value);
            changed();
        }
    }

    private JsonElement get(String name) {
        synchronized (Saves.class) {
            return values(false).get(name);
        }
    }

    private static IllegalArgumentException wrong(String name, String what) {
        return new IllegalArgumentException("saved value " + name + " isn't " + what);
    }

    @Override
    public boolean has(String name) {
        return get(name) != null;
    }

    @Override
    public void remove(String name) {
        synchronized (Saves.class) {
            if (values(false).remove(name) != null) changed();
        }
    }

    @Override
    public Set<String> names() {
        synchronized (Saves.class) {
            return new TreeSet<>(values(false).keySet());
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
        Saves.check(place);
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
