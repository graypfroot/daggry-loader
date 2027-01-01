package daggry.loader;

import daggry.api.ClientMessage;
import daggry.api.Message;
import daggry.api.Place;
import daggry.api.Player;

import java.util.Map;

class Given implements ClientMessage {
    private final Letter<?> letter;
    private final Map<String, Object> values;

    Given(Letter<?> letter, Map<String, Object> values) {
        this.letter = letter;
        this.values = values;
    }

    static final class FromPlayer extends Given implements Message {
        private final Player player;

        FromPlayer(Letter<?> letter, Map<String, Object> values, Player player) {
            super(letter, values);
            this.player = player;
        }

        @Override
        public Player player() {
            return player;
        }

        @Override
        public Player player(String name) {
            return get(name, Player.class, "a player");
        }

        @Override
        public boolean yes(String name, boolean otherwise) {
            return super.yes(name, otherwise);
        }

        @Override
        public Place place(String name, Place otherwise) {
            return super.place(name, otherwise);
        }
    }

    @Override
    public boolean has(String name) {
        if (letter.parts.stream().noneMatch(part -> part.name().equals(name))) throw new IllegalArgumentException("message \"" + letter.words + "\" has no value called " + name);
        return values.containsKey(name);
    }

    final <T> T get(String name, Class<T> type, String what) {
        if (!has(name)) throw new IllegalArgumentException(name + " wasn't given, check has(\"" + name + "\") first or pass a default");
        Object value = values.get(name);
        if (!type.isInstance(value)) throw new IllegalArgumentException(name + " isn't " + what);
        return type.cast(value);
    }

    @Override
    public String text(String name) {
        return get(name, String.class, "text");
    }

    @Override
    public int number(String name) {
        return get(name, Integer.class, "a whole number");
    }

    @Override
    public double decimal(String name) {
        return get(name, Number.class, "a number").doubleValue();
    }

    @Override
    public boolean yes(String name) {
        return get(name, Boolean.class, "true or false");
    }

    @Override
    public Place place(String name) {
        return get(name, Place.class, "a place");
    }
}
