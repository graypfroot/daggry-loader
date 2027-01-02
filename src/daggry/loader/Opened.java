package daggry.loader;

import daggry.api.MenuClick;
import daggry.api.Slots;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;

final class Opened extends Clicks {
    private static final Container NOTHING = new SimpleContainer(0);

    private record Click(daggry.api.Player player, ModMenu menu, Supplier<Box> from, boolean right, boolean shift) implements MenuClick {
        @Override
        public Slots slots() {
            if (from == null) throw new IllegalStateException(menu.name() + " has no slots");
            return new Held(from, null, menu);
        }
    }

    private final ModMenu menu;
    private final Box box;
    private final Supplier<Box> from;
    private final int size;
    private final ItemStack[] looks;
    private int page, seen;

    private Opened(int id, Inventory inventory, ModMenu menu, Box box, Supplier<Box> from) {
        super(menu.type(), id);
        this.menu = menu;
        this.box = box;
        this.from = from;
        this.size = menu.size();
        this.looks = new ItemStack[size];
        for (int place = 0, slot = 0; place < size; place++) addSlot(menu.real(place) ? new Real(slot++) : new Shown(place));
        for (int i = 9; i < 36; i++) addSlot(new Hole(inventory, i));
        for (int i = 0; i < 9; i++) addSlot(new Hole(inventory, i));
    }

    private final class Shown extends Hole {
        Shown(int place) {
            super(NOTHING, place);
        }

        @Override
        public ItemStack getItem() {
            return look(getContainerSlot());
        }

        @Override
        public void set(ItemStack stack) {}

        @Override
        public ItemStack remove(int count) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return false;
        }

        @Override
        public boolean mayPickup(Player player) {
            return false;
        }
    }

    private final class Real extends Hole {
        Real(int slot) {
            super(box, slot);
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return menu.takes(getContainerSlot(), stack);
        }

        @Override
        public boolean allowModification(Player player) {
            return true;
        }
    }

    private ItemStack look(int place) {
        if (seen != menu.changes) Arrays.fill(looks, null);
        seen = menu.changes;
        if (looks[place] == null) looks[place] = look(menu.button(place, page));
        return looks[place];
    }

    private static ItemStack look(ModMenu.Button button) {
        if (button == null || !Bits.exists("item", button.item())) return ItemStack.EMPTY;
        boolean arrow = button == ModMenu.BACK || button == ModMenu.NEXT;
        return Stacks.label(button.item(), button.text().isEmpty() ? List.of() : Stream.of(button.text().split("\n", -1)).<Component>map(line -> white(arrow ? Component.translatable(line) : Component.literal(line))).toList());
    }

    private static MutableComponent white(MutableComponent text) {
        return text.withStyle(style -> style.withItalic(false).withColor(0xffffff));
    }

    @Override
    boolean click(int at, int button, String kind, Player by) {
        if (!by.isAlive()) return true;
        if (at < 0 || at >= size || !(slots.get(at) instanceof Shown)) return false;
        ModMenu.Button pressed = menu.button(at, page);
        boolean shift = kind.equals("QUICK_MOVE"), right = button == 1;
        if (pressed == null || !shift && !kind.equals("PICKUP") || button != 0 && !right) return true;
        if (pressed == ModMenu.BACK || pressed == ModMenu.NEXT) {
            page += pressed == ModMenu.NEXT ? 1 : -1;
            Arrays.fill(looks, null);
        } else if (pressed.run() != null) {
            menu.mod.run("when someone clicked in " + menu.name(), () -> pressed.run().accept(new Click(new Person(menu.mod, by), menu, from, right, shift)));
        }
        return true;
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return !(slot instanceof Shown);
    }

    @Override
    public boolean canDragTo(Slot slot) {
        return !(slot instanceof Shown);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int at) {
        Slot slot = slots.get(at);
        if (slot instanceof Shown || !slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem(), before = stack.copy();
        if (at < size ? !moveItemStackTo(stack, size, slots.size(), true) : !into(stack)) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.set(ItemStack.EMPTY);
        else slot.setChanged();
        return before;
    }

    private boolean into(ItemStack stack) {
        boolean moved = false;
        for (boolean full : new boolean[] {true, false}) for (int i = 0; i < size && !stack.isEmpty(); i++) {
            Slot slot = slots.get(i);
            if (slot instanceof Real && slot.hasItem() == full && slot.mayPlace(stack)) moved |= moveItemStackTo(stack, i, i + 1, false);
        }
        return moved;
    }

    @Override
    public boolean stillValid(Player player) {
        return box == null || from.get() == box;
    }

    @Override
    public void removed(Player player) {
        if (player instanceof ServerPlayer dead && dead.isDeadOrDying() && !getCarried().isEmpty()) {
            Bits.drop(dead, getCarried());
            setCarried(ItemStack.EMPTY);
        }
        super.removed(player);
    }

    static void open(ServerPlayer player, ModMenu menu, Supplier<Box> from) {
        menu.check();
        Box box = from == null ? null : from.get();
        if (from != null && box == null) return;
        int slots = menu.slots(), there = box == null ? 0 : box.getContainerSize();
        if (box == null && slots > 0) throw new IllegalArgumentException(menu.name() + " has slots, so open(menu, slots) has to say whose they are");
        if (slots != there) throw new IllegalArgumentException(menu.name() + " has " + slots + " slots, not " + there);
        ItemStack carried = ItemStack.EMPTY;
        if (player.containerMenu instanceof Opened before) {
            carried = before.getCarried();
            before.setCarried(ItemStack.EMPTY);
            player.containerMenu = player.inventoryMenu;
        }
        ItemStack held = carried;
        var opened = player.openMenu(new SimpleMenuProvider((id, inventory, who) -> {
            Opened made = new Opened(id, inventory, menu, box, from);
            made.setCarried(held);
            return made;
        }, Component.literal(menu.title)));
        if (opened.isEmpty() && !held.isEmpty()) Bits.drop(player, held);
    }

    static void close(LoadedMod mod) {
        MinecraftServer server = Live.current();
        if (server == null) return;
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) if (player.containerMenu instanceof Opened opened && (mod == null || opened.menu.mod == mod)) player.closeContainer();
    }
}
