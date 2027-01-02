package daggry.loader;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import net.minecraft.server.level.ServerPlayer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterOutputStream;

final class Windows {
    private record Open(ModWindow window, int number, Map<String, ModWindow.Field> fields, List<ModWindow.Button> buttons) {}

    private static final int WIDE = 200, TEXT = 300, TITLE = 250;
    private static final int MOST = 15_000, BIGGEST = 200_000;
    private static final Map<UUID, Open> open = new HashMap<>();
    private static int count;

    static boolean show(ServerPlayer player, ModWindow window) {
        window.check();
        int number = count = count + 1 & 0xffffff;
        Open made = new Open(window, number, new LinkedHashMap<>(window.fields), List.copyOf(window.buttons));
        if (!Showing.window(player, number, json(made))) return false;
        open.put(player.getUUID(), made);
        return true;
    }

    static void close(ServerPlayer player) {
        if (open.remove(player.getUUID()) != null) Showing.hide(player);
    }

    static Object now(UUID player) {
        return open.get(player);
    }

    static void left(ServerPlayer player) {
        open.remove(player.getUUID());
    }

    static void tick() {
        for (UUID id : List.copyOf(open.keySet())) {
            Open shown = open.get(id);
            if (shown == null || !shown.window.mod.off) continue;
            ServerPlayer player = Live.server().getPlayerList().getPlayer(id);
            if (player == null) open.remove(id);
            else close(player);
        }
    }

    static void answered(ServerPlayer player, String number, String which, Supplier<JsonObject> values) {
        Open shown = open.get(player.getUUID());
        if (shown == null || !number.equals(Integer.toString(shown.number)) || !which.matches("[0-9]{1,4}")) return;
        open.remove(player.getUUID());
        LoadedMod mod = shown.window.mod;
        int button = Integer.parseInt(which);
        if (button < shown.buttons.size()) {
            ModWindow.Button pressed = shown.buttons.get(button);
            try {
                Filled filled = new Filled(new Person(mod, player), shown.window.title, read(shown.fields, values.get()));
                mod.run("when " + pressed.text() + " was pressed in the window " + shown.window.title, () -> pressed.run().accept(filled), true);
            } catch (Letter.Unfit error) {
                Log.say(mod.id + ": " + player.getName().getString() + " sent something that doesn't fit the window " + Letter.clean(shown.window.title) + ", " + error.getMessage());
            }
        }
        if (!open.containsKey(player.getUUID()) && !player.hasDisconnected()) Showing.hide(player);
    }

    private static Map<String, Object> read(Map<String, ModWindow.Field> fields, JsonObject from) {
        Map<String, Object> values = new HashMap<>();
        fields.forEach((name, field) -> {
            if (!(from.get("f" + values.size()) instanceof JsonPrimitive value)) throw new Letter.Unfit("no " + name);
            values.put(name, read(name, field, value));
        });
        return values;
    }

    private static Object read(String name, ModWindow.Field field, JsonPrimitive value) {
        switch (field.type()) {
            case "number" -> {
                int least = (Integer) field.more().get(0), most = (Integer) field.more().get(1);
                double number = value.isNumber() ? value.getAsDouble() : Double.NaN;
                if (!(number >= Math.min((double) least, (float) least) && number <= Math.max((double) most, (float) most))) throw new Letter.Unfit(name + " isn't " + least + " to " + most);
                if (Math.abs(number - (Integer) field.now()) <= ((double) most - least) * Showing.BLUR) return field.now();
                return (int) Math.max(least, Math.min(most, Math.round(number)));
            }
            case "yes" -> {
                if (value.isString()) throw new Letter.Unfit(name + " isn't on or off");
                return value.isBoolean() ? value.getAsBoolean() : value.getAsDouble() != 0;
            }
            case "choice" -> {
                if (!field.more().contains(value.getAsString())) throw new Letter.Unfit(name + " can't be " + value.getAsString());
                return value.getAsString();
            }
            default -> {
                String text = value.getAsString();
                if (text.length() > ModWindow.LONGEST) throw new Letter.Unfit(name + " is too long");
                return text.equals(field.now()) ? text : text.replaceAll(((String) field.now()).contains("\u00a7") ? "[\\p{Cc}\\p{Cs}]" : "[\\p{Cc}\\p{Cs}\u00a7]", "");
            }
        }
    }

    private static JsonObject one(String key, String value) {
        JsonObject made = new JsonObject();
        made.addProperty(key, value);
        return made;
    }

    private static int wide(String text) {
        return text.lines().mapToInt(line -> line.codePoints().map(letter -> letter < 0x1100 ? 6 : 9).sum()).max().orElse(0);
    }

    private static JsonObject text(String text) {
        JsonObject made = one("type", "plain_message");
        made.add("contents", one("text", text));
        made.addProperty("width", TEXT);
        return made;
    }

    private static JsonObject line(ModWindow.Line line) {
        if (line.item() == null) return text(line.text());
        Bits.item(line.item());
        JsonObject made = one("type", "item"), words = new JsonObject();
        made.add("item", one("id", line.item()));
        words.add("contents", one("text", line.text()));
        words.addProperty("width", Math.min(WIDE, wide(line.text()) + 9));
        made.add("description", words);
        made.addProperty("show_tooltip", false);
        return made;
    }

    private static JsonObject field(String key, String label, ModWindow.Field field) {
        JsonObject made = one("key", key);
        made.add("label", one("text", label));
        switch (field.type()) {
            case "number" -> {
                made.addProperty("type", "number_range");
                made.addProperty("start", (Integer) field.more().get(0));
                made.addProperty("end", (Integer) field.more().get(1));
                made.addProperty("initial", (Integer) field.now());
                made.addProperty("step", 1);
            }
            case "yes" -> {
                made.addProperty("type", "boolean");
                made.addProperty("initial", (Boolean) field.now());
            }
            case "choice" -> {
                made.addProperty("type", "single_option");
                JsonArray all = new JsonArray();
                for (Object choice : field.more()) {
                    JsonObject option = one("id", (String) choice);
                    if (choice.equals(field.now())) option.addProperty("initial", true);
                    all.add(option);
                }
                made.add("options", all);
            }
            default -> {
                made.addProperty("type", "text");
                made.addProperty("initial", (String) field.now());
                made.addProperty("max_length", ModWindow.LONGEST);
            }
        }
        return made;
    }

    private static JsonObject button(JsonObject label, int wide, int number, int which) {
        JsonObject made = new JsonObject(), action = one("type", "dynamic/custom");
        action.addProperty("id", "daggry:window/" + number + "/" + which);
        made.add("label", label);
        made.addProperty("width", wide);
        made.add("action", action);
        return made;
    }

    private static JsonObject json(Open shown) {
        ModWindow window = shown.window;
        JsonObject all = one("type", "multi_action");
        JsonArray body = new JsonArray(), inputs = new JsonArray(), actions = new JsonArray();
        String title = window.title;
        if (wide(title) > TITLE || title.contains("\n")) {
            title = LoadedMod.title(window.mod.id);
            body.add(text(window.title));
        }
        for (ModWindow.Line line : window.body) body.add(line(line));
        shown.fields.forEach((name, field) -> inputs.add(field("f" + inputs.size(), window.asks ? window.title : ModWindow.label(name), field)));
        if (window.asks) inputs.get(0).getAsJsonObject().addProperty("label_visible", false);
        boolean many = shown.buttons.size() > 3;
        for (ModWindow.Button button : shown.buttons) actions.add(button(one("text", button.text()), many ? WIDE * 3 / 4 : WIDE, shown.number, actions.size()));
        all.add("title", one("text", title));
        all.add("body", body);
        all.add("inputs", inputs);
        all.add("actions", actions);
        all.add("exit_action", button(one("translate", shown.fields.isEmpty() ? "gui.back" : "gui.cancel"), WIDE, shown.number, actions.size()));
        all.addProperty("columns", many ? 2 : 1);
        all.addProperty("pause", false);
        all.addProperty("after_action", "none");
        return all;
    }

    static String pack(JsonObject json) {
        ByteArrayOutputStream to = new ByteArrayOutputStream();
        try (DeflaterOutputStream small = new DeflaterOutputStream(to)) {
            small.write(json.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        return to.size() > MOST ? null : HexFormat.of().formatHex(to.toByteArray());
    }

    static JsonObject unpack(String packed) {
        if (packed.length() > MOST * 2) throw new Letter.Unfit("it's too long");
        ByteArrayOutputStream to = new ByteArrayOutputStream() {
            @Override
            public synchronized void write(byte[] bytes, int from, int length) {
                if (count + length > BIGGEST) throw new Letter.Unfit("it's too long");
                super.write(bytes, from, length);
            }
        };
        try (InflaterOutputStream large = new InflaterOutputStream(to)) {
            large.write(HexFormat.of().parseHex(packed));
            large.finish();
            return JsonParser.parseString(to.toString(StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException | IllegalArgumentException | IllegalStateException | JsonParseException | StackOverflowError broken) {
            throw new Letter.Unfit("couldn't read it");
        }
    }
}
