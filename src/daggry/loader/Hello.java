package daggry.loader;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

final class Hello {
    static final int FORMAT = 1;
    static final int ID = 0x64616767;
    static final int BIGGEST = 1_000_000;
    private static final int SHOWN = 8;
    private static final String SCREEN = "daggry:screen";
    private static final int LONGEST = 64_000;
    private static final Set<String> ALL = new HashSet<>();

    private static final class Login {
        volatile boolean answered;
        volatile byte[] answer;
        boolean checked;
        boolean refused;
        boolean friend;
        final Set<String> mods = new HashSet<>();
    }

    private static final Map<Connection, Login> logins = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<UUID, Set<String>> friends = new ConcurrentHashMap<>();

    static boolean hold(Connection connection, boolean unwanted, Consumer<Component> disconnect) {
        if (connection.isMemoryConnection() || unwanted) return false;
        Login login = logins.get(connection);
        if (login == null) {
            logins.put(connection, new Login());
            Wire.ask(connection, question());
            return true;
        }
        if (!login.answered) return true;
        if (login.checked) return login.refused;
        login.checked = true;
        String problem = problem(login);
        login.answer = null;
        if (problem == null) return false;
        login.refused = true;
        disconnect.accept(Component.literal(problem));
        return true;
    }

    static boolean answered(Connection connection, byte[] answer) {
        Login login = logins.get(connection);
        if (login == null || login.answered) return false;
        login.answer = answer != null && answer.length > LONGEST ? new byte[0] : answer;
        login.answered = true;
        return true;
    }

    private static String problem(Login login) {
        boolean needed = !Blocks.made.isEmpty() || !Items.made.isEmpty() || Row.any();
        if (login.answer != null) {
            try {
                JsonObject answer = JsonParser.parseString(new String(login.answer, StandardCharsets.UTF_8)).getAsJsonObject();
                if (answer.get("format").getAsInt() != FORMAT) return "this server has another version of daggry, get the newest one.";
                login.friend = answer.get("ok").getAsBoolean() && (answer.has("kinds") || Blocks.made.stream().allMatch(Body::plain)) && Row.fits(answer);
                if (login.friend) for (JsonElement mod : answer.getAsJsonArray("mods")) login.mods.add(mod.getAsString());
                if (login.friend && answer.has("rows")) login.mods.add(SCREEN);
                if (login.friend || !needed) return null;
            } catch (RuntimeException | StackOverflowError broken) {
                return "couldn't read the answer from your game, get the newest daggry.";
            }
        } else if (!needed) return null;
        Set<String> files = new TreeSet<>();
        for (LoadedMod mod : Mods.all) if (!mod.items.isEmpty() || !mod.blocks.isEmpty()) files.add(mod.file == null ? mod.id : mod.file.getFileName().toString());
        return "this server needs the newest daggry-loader or dagbric, and these in your mods folder:\n\n" + list(files) + message(Settings.modsMessage);
    }

    static String list(Set<String> files) {
        List<String> first = files.stream().limit(SHOWN).toList();
        return String.join("\n", first) + (files.size() > SHOWN ? "\nand " + (files.size() - SHOWN) + " more" : "");
    }

    static String message(String text) {
        return text.isEmpty() ? "" : "\n\n" + text;
    }

    static void joined(Connection connection, ServerPlayer player) {
        Login login = logins.get(connection);
        if (connection.isMemoryConnection()) friends.put(player.getUUID(), ALL);
        else if (login != null && login.friend) friends.put(player.getUUID(), Set.copyOf(login.mods));
    }

    static void left(ServerPlayer player) {
        friends.remove(player.getUUID());
    }

    static boolean friend(UUID player) {
        return friends.containsKey(player);
    }

    static boolean sees(UUID player) {
        return has(player, SCREEN);
    }

    static boolean home(UUID player) {
        return friends.get(player) == ALL;
    }

    static boolean has(UUID player, String mod) {
        Set<String> mods = friends.get(player);
        return mods != null && (mods == ALL || mods.contains(mod));
    }

    static <T> List<T> sorted(List<T> all, ToIntFunction<T> id) {
        List<T> sorted = new ArrayList<>(all);
        sorted.sort(Comparator.comparingInt(id));
        return sorted;
    }

    static <T> int first(List<T> sorted, ToIntFunction<T> id) {
        if (sorted.isEmpty()) return -1;
        int first = id.applyAsInt(sorted.get(0));
        for (int i = 0; i < sorted.size(); i++) if (id.applyAsInt(sorted.get(i)) != first + i) return -2;
        return first;
    }

    static List<Block> blocks() {
        return sorted(Blocks.made, BuiltInRegistries.BLOCK::getId);
    }

    static List<Item> items() {
        List<Item> all = new ArrayList<>(Items.made);
        all.addAll(Items.blocks);
        return sorted(all, BuiltInRegistries.ITEM::getId);
    }

    static int firstState(List<Block> blocks) {
        int first = Integer.MAX_VALUE;
        for (Block block : blocks) for (BlockState state : block.getStateDefinition().getPossibleStates()) first = Math.min(first, Block.BLOCK_STATE_REGISTRY.getId(state));
        return first;
    }

    static boolean synced() {
        return Hello.class.getClassLoader().getResource("net/fabricmc/fabric/impl/registry/sync/RegistrySyncManager.class") != null;
    }

    private static byte[] question() {
        JsonObject all = new JsonObject();
        all.addProperty("format", FORMAT);
        JsonArray mods = new JsonArray();
        for (LoadedMod mod : Mods.all) {
            JsonObject one = new JsonObject();
            one.addProperty("id", mod.id);
            one.addProperty("file", mod.file == null ? mod.id : mod.file.getFileName().toString());
            one.addProperty("hash", mod.hash());
            JsonArray keys = new JsonArray();
            for (ModKey key : mod.keys) keys.add(key.path);
            one.add("keys", keys);
            JsonObject settings = new JsonObject();
            Choices.early(mod).forEach(settings::addProperty);
            if (settings.size() > 0) one.add("settings", settings);
            mods.add(one);
        }
        all.add("mods", mods);
        JsonArray names = new JsonArray(), states = new JsonArray(), kinds = new JsonArray(), things = new JsonArray();
        List<Block> blocks = blocks();
        for (Block block : blocks) {
            names.add(Bits.id(block));
            states.add(block.getStateDefinition().getPossibleStates().size());
            kinds.add(Body.kind(block));
        }
        List<Item> items = items();
        for (Item item : items) things.add(Bits.id(item));
        all.add("blocks", names);
        all.add("states", states);
        all.add("kinds", kinds);
        all.add("items", things);
        all.addProperty("firstBlock", first(blocks, BuiltInRegistries.BLOCK::getId));
        all.addProperty("firstState", firstState(blocks));
        all.addProperty("firstItem", first(items, BuiltInRegistries.ITEM::getId));
        all.addProperty("allStates", Block.BLOCK_STATE_REGISTRY.size());
        all.addProperty("synced", synced());
        all.add("rows", Row.question());
        all.addProperty("message", Settings.modsMessage);
        return all.toString().getBytes(StandardCharsets.UTF_8);
    }
}
