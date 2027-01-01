package daggry.loader;

import daggry.api.Living;
import daggry.api.Place;
import daggry.api.Thing;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

final class Letter<E> {
    private static final int BIGGEST = 12_000;

    static final class Unfit extends RuntimeException {
        Unfit(String why) {
            super(clean(why), null, false, false);
        }
    }

    static String clean(String text) {
        text = text.replaceAll("\\p{C}", "?");
        return text.length() > 100 ? text.substring(0, 100) + "..." : text;
    }

    final String name;
    final String words;
    final Consumer<E> run;
    final List<ModCommand.Part> parts = new ArrayList<>();

    Letter(String words, Consumer<E> run) {
        this.words = words.strip();
        this.run = run;
        String[] all = this.words.split("\\s+");
        name = all[0];
        if (!name.matches("[a-z0-9_-]+")) throw wrong("has to start with a name that only uses a-z, 0-9, - and _");
        Set<String> names = new HashSet<>();
        for (int i = 1; i < all.length; i++) {
            ModCommand.Part part = ModCommand.part(all[i], true, this::wrong);
            if (part.kind() == ModCommand.Kind.FIXED) throw wrong("can only have one name, write <" + part.name() + "> or [" + part.name() + "] for a value");
            if (!parts.isEmpty() && parts.get(parts.size() - 1).optional() && !part.optional()) throw wrong("can only have [optional] values at the end");
            if (!names.add(part.name())) throw wrong("uses " + part.name() + " twice");
            parts.add(part);
        }
    }

    private IllegalArgumentException wrong(String why) {
        return new IllegalArgumentException("message \"" + words + "\" " + why);
    }

    static <E> Letter<E> find(List<Letter<E>> all, String name) {
        for (Letter<E> letter : all) if (letter.name.equals(name)) return letter;
        return null;
    }

    static <E> void add(List<Letter<E>> all, Letter<E> letter) {
        if (find(all, letter.name) != null) throw letter.wrong("is there already, each name can only be used once");
        all.add(letter);
    }

    String pack(Object[] values) {
        if (values == null) values = new Object[] {null};
        long needed = parts.stream().filter(part -> !part.optional()).count();
        if (values.length < needed || values.length > parts.size()) throw wrong("got " + values.length + (values.length == 1 ? " value" : " values"));
        JsonArray all = new JsonArray();
        for (int i = 0; i < values.length; i++) all.add(write(parts.get(i), values[i]));
        byte[] bytes = all.toString().getBytes(StandardCharsets.UTF_8);
        return bytes.length > BIGGEST ? null : HexFormat.of().formatHex(bytes);
    }

    private IllegalArgumentException cant(ModCommand.Part part, Object value, String needs) {
        return wrong("can't have " + (value instanceof String ? "\"" + value + "\"" : value) + " as " + part.name() + ", it needs " + needs);
    }

    private static String range(ModCommand.Part part) {
        return part.min() == Integer.MIN_VALUE ? "a whole number" : "a whole number from " + part.min() + " to " + part.max();
    }

    private static String plain(Object value) {
        if (value instanceof Living living) return living.name();
        if (value instanceof Thing thing) return thing.id();
        return value instanceof String || value instanceof Number || value instanceof Boolean || value instanceof Character ? value.toString() : null;
    }

    private JsonElement write(ModCommand.Part part, Object value) {
        switch (part.kind()) {
            case NUMBER -> {
                if (!(value instanceof Number number) || number.doubleValue() != Math.rint(number.doubleValue()) || number.doubleValue() < part.min() || number.doubleValue() > part.max())
                    throw cant(part, value, range(part));
                return new JsonPrimitive(number.intValue());
            }
            case DECIMAL -> {
                if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())) throw cant(part, value, "a number");
                return new JsonPrimitive(number.doubleValue());
            }
            case YES -> {
                if (!(value instanceof Boolean yes)) throw cant(part, value, "true or false");
                return new JsonPrimitive(yes);
            }
            case PLACE -> {
                if (!(value instanceof Place place)) throw cant(part, value, "a place");
                Saves.check(place);
                JsonArray all = new JsonArray();
                all.add(place.world());
                for (double one : new double[] {place.x(), place.y(), place.z(), place.yaw(), place.pitch()}) all.add(one);
                return all;
            }
            case PLAYER -> {
                if (!(value instanceof daggry.api.Player) && !(value instanceof String)) throw cant(part, value, "a player or a name");
            }
            case ITEM -> {
                if (!(value instanceof Thing) && !(value instanceof String)) throw cant(part, value, "an item");
                String id = ModRecipe.full(plain(value));
                if (!Bits.exists("item", id)) throw cant(part, value, "an item that exists");
                return new JsonPrimitive(id);
            }
            default -> {}
        }
        String text = plain(value);
        if (text == null) throw cant(part, value, "text");
        if (part.kind() == ModCommand.Kind.WORD && !text.matches("\\S+")) throw cant(part, text, "one word, write <" + part.name() + ":text> to allow more");
        return new JsonPrimitive(text);
    }

    Map<String, Object> open(String packed) {
        if (packed.length() > BIGGEST * 2) throw new Unfit("it's too long");
        try {
            JsonArray all = JsonParser.parseString(new String(HexFormat.of().parseHex(packed), StandardCharsets.UTF_8)).getAsJsonArray();
            if (all.size() > parts.size()) throw new Unfit("too many values");
            Map<String, Object> values = new HashMap<>();
            for (int i = 0; i < parts.size(); i++) {
                ModCommand.Part part = parts.get(i);
                if (i < all.size()) values.put(part.name(), read(part, all.get(i)));
                else if (!part.optional()) throw new Unfit("no " + part.name());
            }
            return values;
        } catch (Unfit error) {
            throw error;
        } catch (RuntimeException | StackOverflowError error) {
            throw new Unfit("couldn't read it");
        }
    }

    private static Object read(ModCommand.Part part, JsonElement from) {
        if (part.kind() == ModCommand.Kind.PLACE) {
            JsonArray all = from.getAsJsonArray();
            if (all.size() != 6) throw new Unfit(part.name() + " isn't a place");
            if (!all.get(0).getAsString().matches("[a-z0-9_.:/-]{1,200}")) throw new Unfit(part.name() + " isn't a place");
            Place place = new Place(all.get(0).getAsString(), all.get(1).getAsDouble(), all.get(2).getAsDouble(), all.get(3).getAsDouble(), all.get(4).getAsFloat(), all.get(5).getAsFloat());
            Saves.check(place);
            return place;
        }
        JsonPrimitive value = from.getAsJsonPrimitive();
        switch (part.kind()) {
            case NUMBER -> {
                double number = value.getAsDouble();
                if (!value.isNumber() || number != Math.rint(number) || number < part.min() || number > part.max()) throw new Unfit(part.name() + " isn't " + range(part));
                return (int) number;
            }
            case DECIMAL -> {
                double number = value.getAsDouble();
                if (!value.isNumber() || !Double.isFinite(number)) throw new Unfit(part.name() + " isn't a number");
                return number;
            }
            case YES -> {
                if (!value.isBoolean()) throw new Unfit(part.name() + " isn't true or false");
                return value.getAsBoolean();
            }
            default -> {
                if (!value.isString()) throw new Unfit(part.name() + " isn't text");
                String text = value.getAsString();
                if (part.kind() == ModCommand.Kind.WORD && !text.matches("\\S+")) throw new Unfit(part.name() + " isn't one word");
                if (part.kind() == ModCommand.Kind.ITEM && !Bits.exists("item", text)) throw new Unfit("there's no item called " + text);
                return text;
            }
        }
    }
}
