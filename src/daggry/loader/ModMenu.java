package daggry.loader;

import daggry.api.Menu;
import daggry.api.MenuClick;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

final class ModMenu implements Menu {
    record Button(String item, String text, Consumer<MenuClick> run) {}

    private static final int ROW = 9, MOST_ROWS = 6, MOST = ROW * MOST_ROWS, PAGE = MOST - ROW;
    static final String NAMELESS = "slots() needs a name like \"backpack\", not null";
    static final Button BACK = new Button("arrow", "spectatorMenu.previous_page", null), NEXT = new Button("arrow", "spectatorMenu.next_page", null);

    final LoadedMod mod;
    final String title;
    final boolean early;
    private final StackTraceElement[] line = new Throwable().getStackTrace();
    private final String letters;
    private final int rows, wide;
    private final Map<String, StackTraceElement[]> items = new LinkedHashMap<>();
    String kept = "";
    int changes;
    final Map<Character, Button> buttons = new LinkedHashMap<>();
    final Map<Character, Set<String>> slots = new LinkedHashMap<>();
    final Set<Character> outputs = new LinkedHashSet<>();
    final List<Button> row = new ArrayList<>();

    ModMenu(LoadedMod mod, String title, String... rows) {
        this.mod = mod;
        this.title = ModItem.text("the title of a menu", title);
        this.early = !mod.loaded;
        this.letters = String.join("", rows);
        this.rows = rows.length;
        this.wide = rows.length == 0 ? ROW : rows[0].length();
        for (String one : rows) if (one.length() != wide) throw wrong("has rows with " + wide + " and " + one.length() + " letters, they have to be the same");
        if (!(wide == ROW && rows.length <= MOST_ROWS || wide == 5 && rows.length == 1 || wide == 3 && rows.length == 3)) throw wrong("needs 1 to 6 rows with 9 letters, 1 row with 5 or 3 rows with 3, not " + rows.length + " with " + wide);
    }

    static int size(int size) {
        return (int) ModItem.within("slots", size, 1, MOST);
    }

    static ModMenu chest(LoadedMod mod, String title, int size) {
        List<String> all = new ArrayList<>();
        for (int left = size(size); left > 0; left -= ROW) all.add("s".repeat(Math.min(ROW, left)) + " ".repeat(Math.max(0, ROW - left)));
        ModMenu made = new ModMenu(mod, title, all.toArray(String[]::new));
        made.slot('s');
        return made;
    }

    String name() {
        return "menu \"" + title + "\"";
    }

    private IllegalArgumentException wrong(String why) {
        return new IllegalArgumentException(name() + " " + why);
    }

    private void known(char letter, String already, boolean taken) {
        if (rows == 0) throw wrong("has no rows, so there's no place for " + letter);
        if (letter == ' ') throw wrong("can't use a space as a letter, those places stay empty");
        if (letters.indexOf(letter) < 0) throw wrong("has no " + letter + " in its rows");
        if (taken) throw wrong("already has a " + already + " for " + letter);
    }

    int slots() {
        return kept.length();
    }

    private String item(String item) {
        String id = ModRecipe.full(item);
        if (!mod.loaded) items.putIfAbsent(id, new Throwable().getStackTrace());
        else if (!id.startsWith("#")) Bits.item(item);
        return id;
    }

    void opened() {
        items.forEach((id, used) -> {
            if (id.startsWith("#")) {
                if (BuiltInRegistries.ITEM.stream().noneMatch(one -> in(new ItemStack(one), id))) Log.bad(mod.id + ": " + name() + " uses " + id + ", but no item is in that group", null);
            } else if (!Bits.exists("item", id)) {
                IllegalArgumentException error = wrong("uses " + id + ", no item called that");
                error.setStackTrace(used);
                throw error;
            }
        });
    }

    private static boolean in(ItemStack stack, String group) {
        var key = Bits.key(group.substring(1));
        return key != null && stack.is(TagKey.create(Registries.ITEM, key));
    }

    MenuType<?> type() {
        if (wide == 5) return MenuType.HOPPER;
        if (wide == 3) return MenuType.GENERIC_3x3;
        return List.of(MenuType.GENERIC_9x1, MenuType.GENERIC_9x2, MenuType.GENERIC_9x3, MenuType.GENERIC_9x4, MenuType.GENERIC_9x5, MenuType.GENERIC_9x6).get(size() / ROW - 1);
    }

    int size() {
        return rows > 0 ? letters.length() : ROW * Math.max(1, Math.min(MOST_ROWS, (row.size() + ROW - 1) / ROW));
    }

    boolean real(int place) {
        return place < letters.length() && slots.containsKey(letters.charAt(place));
    }

    int[] places(char letter) {
        if (!slots.containsKey(letter)) throw wrong("has no slots with the letter " + letter);
        return IntStream.range(0, kept.length()).filter(slot -> kept.charAt(slot) == letter).toArray();
    }

    boolean output(int slot) {
        return outputs.contains(kept.charAt(slot));
    }

    boolean fits(int slot, ItemStack stack) {
        Set<String> only = slots.get(kept.charAt(slot));
        return only.isEmpty() || only.stream().anyMatch(one -> one.startsWith("#") ? in(stack, one) : one.equals(Bits.id(stack)));
    }

    boolean takes(int slot, ItemStack stack) {
        return !output(slot) && fits(slot, stack);
    }

    boolean gives(int slot) {
        return outputs.isEmpty() || output(slot);
    }

    Button button(int place, int page) {
        if (rows > 0) return buttons.get(letters.charAt(place));
        int all = row.size(), at = place;
        if (all > MOST) {
            if (place == PAGE && page > 0) return BACK;
            if (place == MOST - 1 && (page + 1) * PAGE < all) return NEXT;
            at = place < PAGE ? page * PAGE + place : all;
        }
        return at < all ? row.get(at) : null;
    }

    void check() {
        for (char letter : letters.toCharArray()) {
            if (letter == ' ' || buttons.containsKey(letter) || slots.containsKey(letter)) continue;
            IllegalArgumentException error = wrong("has the letter " + letter + ", but no button(), item() or slot() for it");
            if (early) error.setStackTrace(line);
            throw error;
        }
    }

    private Menu put(char letter, String item, String text, Consumer<MenuClick> run) {
        known(letter, "slot", slots.containsKey(letter));
        buttons.put(letter, new Button(item(item), ModItem.text("the text of " + letter, text), run));
        changes++;
        return this;
    }

    @Override
    public Menu button(String item, String text, Consumer<MenuClick> run) {
        if (rows > 0) throw wrong("has rows, so a button needs a letter, like button('" + letters.strip().charAt(0) + "', \"" + item + "\", ...)");
        row.add(new Button(item(item), ModItem.text("the text of a button", text), run));
        changes++;
        return this;
    }

    @Override
    public Menu button(char letter, String item, String text, Consumer<MenuClick> run) {
        return put(letter, item, text, run);
    }

    @Override
    public Menu item(char letter, String item, String text) {
        return put(letter, item, text, null);
    }

    @Override
    public Menu slot(char letter, String... only) {
        known(letter, "button", buttons.containsKey(letter));
        Set<String> ids = new LinkedHashSet<>();
        for (String one : only) ids.add(item(one));
        slots.put(letter, ids);
        kept = letters.chars().filter(one -> slots.containsKey((char) one)).mapToObj(Character::toString).collect(Collectors.joining());
        return this;
    }

    @Override
    public Menu output(char letter) {
        slot(letter);
        outputs.add(letter);
        return this;
    }

    @Override
    public String toString() {
        return "\"" + title + "\" " + rows + " rows, buttons " + (rows == 0 ? row.size() + " in a list" : buttons.keySet()) + ", slots " + slots + ", outputs " + outputs;
    }
}
