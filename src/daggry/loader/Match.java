package daggry.loader;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

final class Match {
    record Deal(Connection connection, Set<String> mods, Set<String> items, Set<String> keys) {}

    static volatile Deal deal;
    static volatile String warning;

    static byte[] answer() {
        JsonObject answer = new JsonObject();
        answer.addProperty("format", Hello.FORMAT);
        answer.addProperty("ok", true);
        answer.addProperty("kinds", true);
        answer.add("rows", Row.known());
        JsonArray mods = new JsonArray();
        for (LoadedMod mod : Mods.all) mods.add(mod.id);
        answer.add("mods", mods);
        return answer.toString().getBytes(StandardCharsets.UTF_8);
    }

    static String apply(Connection connection, byte[] question) {
        deal = null;
        warning = null;
        JsonObject all;
        Map<String, JsonObject> mods = new TreeMap<>();
        List<String> blocks, items, kinds;
        List<Integer> states = new ArrayList<>();
        int firstBlock, firstItem, firstState, allStates;
        boolean synced;
        Map<Row<?>, Row.Wanted> rows = new LinkedHashMap<>();
        String message;
        try {
            all = JsonParser.parseString(new String(question, StandardCharsets.UTF_8)).getAsJsonObject();
            if (all.get("format").getAsInt() != Hello.FORMAT) return "this server has another version of daggry, get the newest one.";
            for (JsonElement mod : all.getAsJsonArray("mods")) mods.put(mod.getAsJsonObject().get("id").getAsString(), mod.getAsJsonObject());
            blocks = names(all.getAsJsonArray("blocks"));
            items = names(all.getAsJsonArray("items"));
            kinds = all.has("kinds") ? texts(all.getAsJsonArray("kinds")) : null;
            for (JsonElement count : all.getAsJsonArray("states")) states.add(count.getAsInt());
            firstBlock = all.get("firstBlock").getAsInt();
            firstItem = all.get("firstItem").getAsInt();
            firstState = all.has("firstState") ? all.get("firstState").getAsInt() : -1;
            allStates = all.get("allStates").getAsInt();
            synced = all.get("synced").getAsBoolean() && Hello.synced();
            message = all.get("message").getAsString();
            if (all.has("rows")) for (var one : all.getAsJsonObject("rows").entrySet()) {
                Row<?> row = Row.named(one.getKey());
                Row.Wanted wanted = Row.Wanted.read(one.getValue().getAsJsonObject());
                if (row == null && wanted.needed()) return "this server has a newer daggry, get the newest one.";
                if (row != null) rows.put(row, wanted);
            }
            if (states.size() != blocks.size() || kinds != null && kinds.size() != blocks.size()) throw new IllegalStateException("blocks don't add up");
        } catch (RuntimeException | StackOverflowError broken) {
            Log.bad("couldn't read what the server sent", broken);
            return "couldn't read what this server sent about its mods.";
        }

        List<Block> ourBlocks = Hello.blocks();
        List<Item> ourItems = Hello.items();
        Map<String, Block> blockByName = new HashMap<>();
        Map<String, Item> itemByName = new HashMap<>();
        for (Block block : ourBlocks) blockByName.put(Bits.id(block), block);
        for (Item item : ourItems) itemByName.put(Bits.id(item), item);
        Set<String> missing = new TreeSet<>();
        for (int i = 0; i < blocks.size(); i++) {
            Block block = blockByName.get(blocks.get(i));
            if (block == null || block.getStateDefinition().getPossibleStates().size() != states.get(i) || (kinds == null ? !Body.plain(block) : !kinds.get(i).equals(Body.kind(block)))) missing.add(mod(blocks.get(i)));
        }
        for (String item : items) if (!itemByName.containsKey(item)) missing.add(mod(item));
        rows.forEach((row, wanted) -> (row.needed() ? row.missing(wanted) : Set.<String>of()).forEach(name -> missing.add(mod(name))));
        if (!missing.isEmpty()) return missing(missing, mods) + Hello.message(message);

        if (!synced && !blocks.isEmpty() && Mth.ceillog2(allStates) != Mth.ceillog2(Block.BLOCK_STATE_REGISTRY.size()))
            return "you have a lot more or a lot fewer blocks from mods than this server, so they don't fit together.\ntake out the mods this server doesn't have.";
        if (!synced && !rows.entrySet().stream().allMatch(row -> row.getKey().numbers(row.getValue())) || !synced && !number(blocks, firstBlock, firstState, ourBlocks, blockByName, items, firstItem, ourItems, itemByName))
            return "this server counts its blocks and items differently, so your game can't read them.";

        if (!synced) rows.forEach(Row::number);

        Set<String> keys = new HashSet<>(), different = new TreeSet<>(), others = new TreeSet<>();
        mods.forEach((id, mod) -> {
            for (JsonElement key : mod.getAsJsonArray("keys")) keys.add(id + "/" + key.getAsString());
            LoadedMod ours = Mods.byId(id);
            if (ours != null && !ours.hash().equals(mod.get("hash").getAsString())) (Choices.others(ours, mod).isEmpty() ? different : others).add(mod.get("file").getAsString());
        });
        if (!others.isEmpty()) warning = "this server has other settings for " + Hello.list(others).replace("\n", ", ") + ", some things may look wrong";
        if (!different.isEmpty()) warning = "this server has another version of " + Hello.list(different).replace("\n", ", ") + ", some things may look wrong";
        deal = new Deal(connection, Set.copyOf(mods.keySet()), new HashSet<>(items), keys);
        return null;
    }

    private static List<String> texts(JsonArray from) {
        List<String> texts = new ArrayList<>();
        for (JsonElement text : from) texts.add(text.getAsString());
        return texts;
    }

    private static List<String> names(JsonArray from) {
        List<String> names = texts(from);
        if (new HashSet<>(names).size() != names.size()) throw new IllegalStateException("the same name twice");
        return names;
    }

    private static String mod(String id) {
        return id.substring(0, Math.max(0, id.indexOf(':')));
    }

    private static String missing(Set<String> missing, Map<String, JsonObject> mods) {
        Set<String> files = new TreeSet<>();
        for (String id : missing) {
            String file = mods.containsKey(id) ? mods.get(id).get("file").getAsString() : id;
            String why = Mods.failed.get(id), others = Choices.others(Mods.byId(id), mods.get(id));
            files.add(!others.isEmpty() ? file + ", put this in your " + id + ".txt and restart: " + others : why != null ? file + ", yours has an error: " + why : Mods.byId(id) != null ? file + ", yours is another version" : file);
        }
        return "this server needs these in your mods folder:\n\n" + Hello.list(files) + "\n\nask the server owner for the files.";
    }

    private static boolean number(List<String> blocks, int firstBlock, int firstState, List<Block> ourBlocks, Map<String, Block> blockByName, List<String> items, int firstItem, List<Item> ourItems, Map<String, Item> itemByName) {
        int block = Hello.first(ourBlocks, BuiltInRegistries.BLOCK::getId), item = Hello.first(ourItems, BuiltInRegistries.ITEM::getId);
        int state = Hello.firstState(ourBlocks);
        if (!blocks.isEmpty() && (block < 0 || block != firstBlock || firstState >= 0 && state != firstState) || !items.isEmpty() && (item < 0 || item != firstItem)) return false;
        List<Block> blockOrder = order(blocks, ourBlocks, blockByName);
        List<Item> itemOrder = order(items, ourItems, itemByName);
        if (block >= 0) {
            for (Block one : blockOrder) {
                Bits.number(BuiltInRegistries.BLOCK, one, one.builtInRegistryHolder(), block++);
                for (BlockState each : one.getStateDefinition().getPossibleStates()) Block.BLOCK_STATE_REGISTRY.addMapping(each, state++);
            }
        }
        if (item >= 0) for (Item one : itemOrder) Bits.number(BuiltInRegistries.ITEM, one, one.builtInRegistryHolder(), item++);
        return true;
    }

    private static <T> List<T> order(List<String> names, List<T> ours, Map<String, T> byName) {
        List<T> order = new ArrayList<>();
        for (String name : names) order.add(byName.get(name));
        Set<T> taken = new HashSet<>(order);
        for (T one : ours) if (!taken.contains(one)) order.add(one);
        return order;
    }
}
