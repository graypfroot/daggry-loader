package daggry.loader;

import daggry.api.Slots;
import daggry.api.Thing;

import net.minecraft.world.item.ItemStack;

import java.util.function.Supplier;
import java.util.stream.IntStream;

final class Held implements Slots {
    private final Supplier<Box> box;
    private final int[] which;
    private final ModMenu menu;

    Held(Supplier<Box> box, int[] which, ModMenu menu) {
        this.box = box;
        this.which = which;
        this.menu = menu;
    }

    Held(Supplier<Box> box, int[] which) {
        this(box, which, null);
    }

    private int[] which(Box in) {
        return in == null ? new int[0] : which != null ? which : IntStream.range(0, in.getContainerSize()).toArray();
    }

    Supplier<Box> all() {
        if (which != null) throw new IllegalArgumentException("open() needs all slots, not only the ones from at()");
        return box;
    }

    @Override
    public int size() {
        return which(box.get()).length;
    }

    @Override
    public Slots at(char letter) {
        Box in = box.get();
        if (in == null) return this;
        ModMenu look = menu == null ? in.look : menu;
        if (look == null) throw new IllegalArgumentException("these slots have no letters, use at(0)");
        int[] with = look.places(letter);
        return new Held(box, IntStream.of(which(in)).filter(at -> IntStream.of(with).anyMatch(one -> one == at)).toArray(), menu);
    }

    @Override
    public Slots at(int slot) {
        Box in = box.get();
        if (in == null) return this;
        int[] all = which(in);
        if (slot < 0 || slot >= all.length) throw new IllegalArgumentException("there's no slot " + slot + ", only 0 to " + (all.length - 1));
        return new Held(box, new int[] {all[slot]}, menu);
    }

    @Override
    public Thing item() {
        Box in = box.get();
        String id = IntStream.of(which(in)).mapToObj(at -> in.getItem(at)).filter(stack -> !stack.isEmpty()).map(Bits::id).findFirst().orElse("minecraft:air");
        return () -> id;
    }

    @Override
    public int count() {
        Box in = box.get();
        int count = 0;
        for (int at : which(in)) count += in.getItem(at).getCount();
        return count;
    }

    @Override
    public int count(String item) {
        Bits.item(item);
        String id = ModRecipe.full(item);
        Box in = box.get();
        int count = 0;
        for (int at : which(in)) if (Bits.id(in.getItem(at)).equals(id)) count += in.getItem(at).getCount();
        return count;
    }

    @Override
    public boolean give(String item, int count) {
        if (count < 1) throw new IllegalArgumentException("can't give " + count + " of " + item);
        ItemStack one = new ItemStack(Bits.item(item));
        Box in = box.get();
        int[] all = which(in);
        int most = in == null ? 0 : Math.min(in.getMaxStackSize(), one.getMaxStackSize()), room = 0;
        for (int at : all) room += in.getItem(at).isEmpty() ? most : Stacks.same(in.getItem(at), one) ? Math.max(0, most - in.getItem(at).getCount()) : 0;
        if (room < count) return false;
        for (boolean empty : new boolean[] {false, true}) for (int at : all) {
            ItemStack there = in.getItem(at);
            if (there.isEmpty() != empty || !empty && !Stacks.same(there, one)) continue;
            int now = Math.min(count, most - there.getCount());
            if (now <= 0) continue;
            ItemStack more = empty ? one.copy() : there.copy();
            more.setCount(there.getCount() + now);
            in.setItem(at, more);
            count -= now;
        }
        return true;
    }

    @Override
    public boolean take(String item, int count) {
        if (count < 1) throw new IllegalArgumentException("can't take " + count + " of " + item);
        if (count(item) < count) return false;
        String id = ModRecipe.full(item);
        Box in = box.get();
        for (int at : which(in)) {
            if (count == 0 || !Bits.id(in.getItem(at)).equals(id)) continue;
            int now = Math.min(count, in.getItem(at).getCount());
            in.removeItem(at, now);
            count -= now;
        }
        return true;
    }

    @Override
    public void clear() {
        Box in = box.get();
        for (int at : which(in)) in.setItem(at, ItemStack.EMPTY);
    }
}
