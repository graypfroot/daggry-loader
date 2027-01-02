package daggry.loader;

import daggry.api.Item;
import daggry.api.ItemHit;
import daggry.api.ItemUse;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ModItem implements Item {
    static final Set<String> EATEN = Set.of("minecraft:carrot", "minecraft:potato", "minecraft:sweet_berries", "minecraft:glow_berries");
    static final List<String> DIGS = List.of("pickaxe", "axe", "shovel", "hoe");
    static final List<String> WORN = List.of("helmet", "chestplate", "leggings", "boots");

    private static final Pattern KIND = Pattern.compile("minecraft:(?:.*_)?(sword|pickaxe|axe|shovel|hoe|helmet|chestplate|leggings|boots|bow|shears)");
    private static final Pattern NOT_YET = Pattern.compile("minecraft:(?!milk_bucket$)(.*_(spear|boat|raft|map|book|dye|harness|cushion|pattern|template|bundle|egg|arrow|seeds|stick|frame|minecart|armor|potion|bucket|charge|pearl)"
        + "|music_disc_.*|(firework|fishing)_.*|arrow|book|brush|bucket|bundle|map|mace|lead|potion|minecart|egg|ice_ball|snowball|shield|elytra|trident|crossbow|saddle|spyglass|compass|recovery_compass|clock"
        + "|painting|armor_stand|name_tag|goat_horn|totem_of_undying|end_crystal|ender_eye|experience_bottle|ominous_bottle|glass_bottle|bone_meal|ink_sac|glow_ink_sac|honeycomb|cocoa_beans|pitcher_pod"
        + "|redstone|string|flint_and_steel|disc_fragment_5|blaze_powder|lapis_lazuli)");

    private static final Pattern SINGLE = Pattern.compile("minecraft:(.*_(stew|soup)|milk_bucket)");
    private static final Pattern NAME = Pattern.compile("minecraft:[a-z0-9_]+");
    static final int MOST_USES = 1_000_000;
    private static final int LEAST_REPAIRED = 4;
    private static final Set<String> told = ConcurrentHashMap.newKeySet();

    final LoadedMod mod;
    final String path;
    final List<Consumer<ItemUse>> use = new CopyOnWriteArrayList<>();
    final List<Consumer<ItemUse>> eat = new CopyOnWriteArrayList<>();
    final List<Consumer<ItemHit>> hit = new CopyOnWriteArrayList<>();
    private final Map<String, Object> set = new LinkedHashMap<>();
    private final Map<String, StackTraceElement[]> lines = new HashMap<>();
    String name;
    Path texture;
    Path worn;
    List<String> lore = List.of();
    boolean glint;
    volatile boolean undressed;
    Map<String, Object> fixed;

    ModItem(LoadedMod mod, String path) {
        this.mod = mod;
        this.path = path;
        this.texture = mod.files.resolve(path + ".png");
        this.name = LoadedMod.title(path);
    }

    void tell(String problem) {
        if (told.add(id() + problem)) Log.bad(id() + " " + problem, null);
    }

    @SuppressWarnings("unchecked")
    <T> T get(String what) {
        return (T) set.get(what);
    }

    boolean has(String what) {
        return set.containsKey(what);
    }

    Map<String, Object> settings() {
        Map<String, Object> all = new LinkedHashMap<>(set);
        if (!has("like") && !has("durability")) all.putIfAbsent("stack size", 64);
        return all;
    }

    Map<String, Object> fixed() {
        Map<String, Object> all = new HashMap<>();
        all.put("like", set.get("like"));
        return all;
    }

    String like() {
        return (String) (fixed == null ? set : fixed).get("like");
    }

    String kind() {
        String like = like();
        Matcher match = KIND.matcher(like == null ? "" : like);
        return match.matches() ? match.group(1) : "";
    }

    boolean breaks() {
        Integer uses = get("durability");
        return uses != null && uses > 0;
    }

    boolean held() {
        return like() == null && (has("durability") || has("damage") || has("attack speed"));
    }

    boolean hits() {
        return has("damage") || has("attack speed") || !hit.isEmpty();
    }

    boolean stacks() {
        Integer uses = get("durability"), size = get("stack size");
        return size != null ? size > 1 : (uses == null || uses == 0) && kind().isEmpty() && (like() == null || !SINGLE.matcher(like()).matches());
    }

    void check() {
        String kind = kind();
        boolean digs = DIGS.contains(kind), armor = WORN.contains(kind), bow = kind.equals("bow");
        Integer uses = get("durability");
        boolean breaks = uses == null ? !kind.isEmpty() : uses > 0;
        boolean edible = has("food") || has("drink") || has("like") && kind.isEmpty();
        need("mining speed", digs, "needs like(\"iron_pickaxe\") or another pickaxe, axe, shovel or hoe for miningSpeed()");
        need("armor", armor, "needs like(\"iron_helmet\") or another helmet, chestplate, leggings or boots for armor()");
        need("worn", armor, "needs like(\"iron_helmet\") or another helmet, chestplate, leggings or boots for wornTexture()");
        need("enchanting", !kind.isEmpty(), "needs like(\"iron_sword\") or another tool, weapon or armor for enchanting()");
        need("repair", breaks, "needs durability() for repairWith()");
        need("repair", uses == null || uses >= LEAST_REPAIRED, "needs a durability of " + LEAST_REPAIRED + " or more for repairWith(), an anvil repairs a quarter at a time");
        need("damage", hit.isEmpty() || !Double.valueOf(0).equals(get("damage")), "needs damage() above 0 for onHit(), use e.damage(0) inside it");
        need("stack size", !breaks || Integer.valueOf(1).equals(get("stack size")), "can't stack because it has durability, take out stackSize()");
        for (String what : List.of("damage", "attack speed")) need(what, !bow, "is a bow, damage() and attackSpeed() don't change its arrows. use onHit(e -> e.damage(e.damage() * 2))");
        for (String what : List.of("food", "drink")) need(what, !armor && !bow, "can't be food, a right click already " + (armor ? "puts it on" : "draws the bow"));
        for (String what : List.of("always eat", "eat time", "leftover", "eat")) need(what, edible, "needs food() or drink(), you can't eat it yet");
    }

    private void need(String what, boolean fine, String why) {
        if (fine || !lines.containsKey(what)) return;
        IllegalArgumentException error = new IllegalArgumentException(id() + " " + why);
        error.setStackTrace(lines.get(what));
        throw error;
    }

    private Item changed(String what) {
        mod.onlyWhileLoading("change " + id());
        lines.put(what, new Throwable().getStackTrace());
        return this;
    }

    private Item set(String what, Object value) {
        changed(what);
        set.put(what, value);
        return this;
    }

    static double within(String what, double value, double least, double most) {
        if (value >= least && value <= most) return value;
        throw new IllegalArgumentException(what + " has to be " + plain(least) + " to " + plain(most) + ", not " + plain(value));
    }

    static <T> T given(T value, String problem) {
        if (value == null) throw new IllegalArgumentException(problem);
        return value;
    }

    static String text(String what, String text) {
        return given(text, what + " is null, use \"\" for none");
    }

    private static String plain(double value) {
        return value == Math.rint(value) && Math.abs(value) < 1e15 ? Long.toString((long) value) : Double.toString(value);
    }

    static int ticks(double items) {
        return (int) Math.round(within("fuel", items, 0, 160) * 200);
    }

    @Override
    public String id() {
        return mod.id + ":" + path;
    }

    @Override
    public Item name(String name) {
        mod.onlyWhileLoading("name " + id());
        this.name = name;
        return this;
    }

    @Override
    public Item stackSize(int size) {
        return set("stack size", (int) within("stack size", size, 1, 99));
    }

    @Override
    public Item texture(String file) {
        changed("texture");
        texture = mod.files.resolve(file);
        return this;
    }

    @Override
    public Item lore(String... lines) {
        changed("lore");
        lore = List.of(lines);
        return this;
    }

    @Override
    public Item glint() {
        changed("glint");
        glint = true;
        return this;
    }

    @Override
    public Item fireproof() {
        return set("fireproof", true);
    }

    @Override
    public Item fuel(double items) {
        return set("fuel", ticks(items));
    }

    @Override
    public Item like(String item) {
        String full = ModRecipe.full(item);
        if (!full.startsWith("minecraft:")) throw new IllegalArgumentException("like() only takes minecraft's own items, not " + item);
        if (NOT_YET.matcher(full).matches())
            throw new IllegalArgumentException("like(\"" + item + "\") doesn't work yet. these do: tools, swords, armor, bow, shears, food and plain things like coal");
        if (!NAME.matcher(full).matches()) throw new IllegalArgumentException("no item called " + item + ", names only use a-z, 0-9 and _");
        return set("like", full);
    }

    @Override
    public Item durability(int uses) {
        return set("durability", (int) within("durability", uses, 0, MOST_USES));
    }

    @Override
    public Item repairWith(String item) {
        return set("repair", ModRecipe.full(item));
    }

    @Override
    public Item enchanting(int level) {
        return set("enchanting", (int) within("enchanting", level, 1, 100));
    }

    @Override
    public Item miningSpeed(double speed) {
        return set("mining speed", within("mining speed", speed, 1, 10_000));
    }

    @Override
    public Item damage(double damage) {
        return set("damage", within("damage", damage, 0, 2048));
    }

    @Override
    public Item attackSpeed(double speed) {
        return set("attack speed", within("attack speed", speed, 0.1, 1024));
    }

    @Override
    public Item armor(int points) {
        return set("armor", (int) within("armor", points, 0, 30));
    }

    @Override
    public Item wornTexture(String file) {
        changed("worn");
        worn = mod.files.resolve(file);
        return this;
    }

    @Override
    public Item food(int hunger, double saturation) {
        within("hunger", hunger, 0, 20);
        within("saturation", saturation, 0, 20);
        if (hunger == 0 && saturation > 0) throw new IllegalArgumentException("food that gives saturation has to give hunger too");
        set("saturation", saturation);
        return set("food", hunger);
    }

    @Override
    public Item drink() {
        return set("drink", true);
    }

    @Override
    public Item alwaysEat() {
        return set("always eat", true);
    }

    @Override
    public Item eatTime(double seconds) {
        return set("eat time", within("eat time", seconds, 0.05, 60));
    }

    @Override
    public Item leftover(String item) {
        return set("leftover", ModRecipe.full(item));
    }

    @Override
    public Item onUse(Consumer<ItemUse> run) {
        use.add(run);
        return this;
    }

    @Override
    public Item onEat(Consumer<ItemUse> run) {
        changed("eat");
        eat.add(run);
        return this;
    }

    @Override
    public Item onHit(Consumer<ItemHit> run) {
        hit.add(run);
        return this;
    }
}
