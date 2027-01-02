package daggry.loader;

import daggry.api.Player;
import daggry.api.WindowUse;

import java.util.Map;

record Filled(Player player, String title, Map<String, Object> values) implements WindowUse {
    private <T> T get(String name, Class<T> type, String what) {
        has(name);
        Object value = values.get(name);
        if (type.isInstance(value)) return type.cast(value);
        throw new IllegalArgumentException(name + " isn't " + what + ", it's " + (value instanceof Integer ? "a number, use number()" : value instanceof Boolean ? "on or off, use yes()" : "text, use text()"));
    }

    @Override
    public boolean has(String name) {
        if (!values.containsKey(name)) throw new IllegalArgumentException("window \"" + title + "\" has nothing called " + name);
        return true;
    }

    @Override
    public String text(String name) {
        return get(name, String.class, "text");
    }

    @Override
    public int number(String name) {
        return get(name, Integer.class, "a number");
    }

    @Override
    public double decimal(String name) {
        return number(name);
    }

    @Override
    public boolean yes(String name) {
        return get(name, Boolean.class, "on or off");
    }
}
