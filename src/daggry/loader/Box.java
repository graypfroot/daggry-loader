package daggry.loader;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.IntStream;

final class Box extends SimpleContainer implements WorldlyContainer {
    private static final String ODD = "!", OUTPUT = ">", SLOT = "[0-9]+[" + ODD + OUTPUT + "]?";
    private static boolean told;
    private final Runnable changed;
    private final List<JsonArray> unread = new ArrayList<>();
    private final boolean ready;
    final ModMenu look;
    boolean dirty, gone;
    Supplier<Box> now = () -> this;

    Box(int size, ModMenu look, JsonObject from, Runnable changed) {
        super(size);
        this.look = look;
        this.changed = changed;
        if (from != null) try {
            String letters = from.has("letters") ? from.get("letters").getAsString() : "";
            read(from, places(letters));
            fill(letters);
            dirty = look != null && !look.kept.equals(letters);
        } catch (RuntimeException broken) {
            Log.bad("couldn't read all saved slots, this was in them: " + from, broken);
        }
        ready = true;
    }

    static int stacks(JsonObject slots) {
        int unread = slots.has("unread") ? slots.getAsJsonArray("unread").size() : 0;
        return unread + (int) slots.keySet().stream().filter(key -> key.matches(SLOT)).count();
    }

    private static String mark(String slot) {
        return slot.endsWith(ODD) ? ODD : slot.endsWith(OUTPUT) ? OUTPUT : "";
    }

    private static List<String> places(String letters) {
        return IntStream.range(0, letters.length()).mapToObj(at -> letters.charAt(at) + "" + letters.substring(0, at).chars().filter(one -> one == letters.charAt(at)).count()).toList();
    }

    private void read(JsonObject from, List<String> places) {
        for (var one : from.entrySet()) {
            if (!one.getKey().matches(SLOT)) continue;
            String mark = mark(one.getKey());
            int at = Integer.parseInt(one.getKey().replace(mark, ""));
            JsonArray item = new JsonArray();
            item.add(from.get("v").getAsInt());
            item.add(one.getValue().getAsString());
            item.add(at);
            if (at < places.size()) item.add(places.get(at) + mark);
            unread.add(item);
        }
        if (from.has("unread")) from.getAsJsonArray("unread").forEach(item -> unread.add(item.getAsJsonArray().deepCopy()));
    }

    private static ItemStack stack(JsonArray item) {
        try {
            return Stacks.read(item.get(0).getAsInt(), item.get(1).getAsString());
        } catch (RuntimeException error) {
            Log.bad("couldn't read an item, keeping it as it is: " + item, error);
            return ItemStack.EMPTY;
        }
    }

    private void fill(String letters) {
        if (getContainerSize() == 0) return;
        List<String> before = places(letters), now = places(look == null ? "" : look.kept);
        Map<JsonArray, ItemStack> stacks = new IdentityHashMap<>();
        for (JsonArray item : unread) stacks.put(item, stack(item));
        for (boolean anywhere : new boolean[] {false, true}) for (JsonArray item : List.copyOf(unread)) {
            ItemStack stack = stacks.get(item);
            int at = item.get(2).getAsInt();
            if (anywhere) at = IntStream.range(0, getContainerSize()).filter(slot -> getItem(slot).isEmpty() && (look == null || look.takes(slot, stack))).findFirst().orElse(-1);
            else if (look != null && item.size() > 3) {
                String place = item.get(3).getAsString(), mark = mark(place);
                place = place.substring(0, place.length() - mark.length());
                int home = now.indexOf(place);
                boolean renamed = before.indexOf(place) == at && at < now.size() && letters.indexOf(look.kept.charAt(at)) < 0;
                if (home < 0 && !renamed) continue;
                if (home >= 0) at = home;
                boolean fine = home >= 0 ? look.fits(at, stack) || mark.equals(ODD) : look.takes(at, stack) || mark.equals(OUTPUT) && look.output(at);
                if (!fine && !stack.isEmpty()) continue;
                item.set(2, new JsonPrimitive(at));
                item.set(3, new JsonPrimitive(now.get(at) + mark));
            }
            if (at < 0 || at >= getContainerSize() || !getItem(at).isEmpty() || stack.isEmpty()) continue;
            setItem(at, stack);
            unread.removeIf(one -> one == item);
        }
        if (!unread.isEmpty()) tell();
    }

    static void tell() {
        if (!told) Log.say("some saved items don't fit anymore or their mod isn't here. they're kept until they fit again, or drop when you break the block");
        told = true;
    }

    JsonObject save() {
        JsonObject to = new JsonObject();
        to.addProperty("v", Stacks.version());
        if (look != null) to.addProperty("letters", look.kept);
        for (int at = 0; at < getContainerSize(); at++) if (!getItem(at).isEmpty()) to.addProperty(at + (look == null || look.takes(at, getItem(at)) ? "" : look.output(at) ? OUTPUT : ODD), Stacks.text(getItem(at)));
        if (!unread.isEmpty()) {
            JsonArray all = new JsonArray();
            unread.forEach(all::add);
            to.add("unread", all);
        }
        dirty = false;
        return isEmpty() && unread.isEmpty() ? null : to;
    }

    void close() {
        gone = true;
        clearContent();
    }

    List<ItemStack> empty() {
        List<ItemStack> all = new ArrayList<>();
        for (int at = 0; at < getContainerSize(); at++) if (!getItem(at).isEmpty()) all.add(getItem(at));
        close();
        unread.removeIf(item -> {
            ItemStack stack = stack(item);
            return !stack.isEmpty() && all.add(stack);
        });
        return all;
    }

    @Override
    public void setItem(int at, ItemStack stack) {
        int count = stack.getCount();
        super.setItem(at, stack);
        stack.setCount(count);
    }

    @Override
    public void setChanged() {
        super.setChanged();
        if (!ready || gone) return;
        dirty = true;
        changed.run();
    }

    @Override
    public boolean stillValid(Player player) {
        return !gone;
    }

    private boolean here() {
        return !gone && now.get() == this;
    }

    @Override
    public boolean canPlaceItem(int at, ItemStack stack) {
        return here() && (look == null || look.takes(at, stack));
    }

    @Override
    public boolean canTakeItem(Container to, int at, ItemStack stack) {
        return here();
    }

    @Override
    public int[] getSlotsForFace(Direction side) {
        return here() ? IntStream.range(0, getContainerSize()).toArray() : new int[0];
    }

    @Override
    public boolean canPlaceItemThroughFace(int at, ItemStack stack, Direction side) {
        return canPlaceItem(at, stack);
    }

    @Override
    public boolean canTakeItemThroughFace(int at, ItemStack stack, Direction side) {
        return here() && (look == null || look.gives(at));
    }
}
