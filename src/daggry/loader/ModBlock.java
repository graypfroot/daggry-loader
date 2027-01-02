package daggry.loader;

import daggry.api.BlockEvent;
import daggry.api.BlockPlace;
import daggry.api.BlockStep;
import daggry.api.BlockUse;
import daggry.api.CustomBlock;
import daggry.api.Menu;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

final class ModBlock implements CustomBlock {
    record Drop(String item, int least, int most) {}

    record Beat<E>(int ticks, Consumer<E> run) {}

    static final List<String> TOOLS = List.of("pickaxe", "axe", "shovel", "hoe");
    static final List<String> LEVELS = List.of("wood", "stone", "iron", "diamond");
    private static final Set<String> SOLID = Set.of("cube", "slab", "stairs", "wall", "fence", "pane", "carpet", "pillar");
    private static final Set<String> FLOOR = Set.of("cube", "slab", "stairs", "pillar");
    private static final Set<String> LOOSE = Set.of("cube", "slab", "carpet", "pillar");
    private static final Set<String> OPEN = Set.of("plant", "tall_plant", "crop", "button", "pressure_plate", "torch");
    private static final Set<String> FLAT = Set.of("plant", "tall_plant", "crop", "door", "trapdoor", "pane", "ladder", "torch");
    private static final Set<String> STIFF = Set.of("wall", "door", "tall_plant", "crop");
    private static final Set<String> FEEL = Set.of("hardness", "unbreakable", "tool", "tool level", "light", "sound", "slippery");
    private static final List<String> SEEN = List.of("bouncy", "grows on", "power", "slippery");
    private static final List<String> ONCE = List.of("unbreakable", "walkThrough", "states");
    static final String CLEAR = "see-through picture";
    static final int STAGES = 8;
    private static final int MOST_STATES = 16;

    final LoadedMod mod;
    final String path;
    final Map<String, Path> textures = new LinkedHashMap<>();
    final List<Drop> drops = new ArrayList<>();
    final List<Consumer<BlockUse>> use = new CopyOnWriteArrayList<>();
    final List<Consumer<BlockPlace>> place = new CopyOnWriteArrayList<>();
    final List<Consumer<BlockEvent>> remove = new CopyOnWriteArrayList<>();
    final List<Consumer<BlockEvent>> power = new CopyOnWriteArrayList<>();
    final List<Beat<BlockStep>> step = new CopyOnWriteArrayList<>();
    final List<Beat<BlockEvent>> every = new CopyOnWriteArrayList<>();
    private final Map<String, Object> set = new LinkedHashMap<>();
    private final Map<String, Integer> lights = new TreeMap<>(), powers = new TreeMap<>();
    private final Map<String, StackTraceElement[]> lines = new HashMap<>();
    private Path front;
    final Map<String, String> sounds = new ConcurrentSkipListMap<>();
    String name;
    Map<String, Object> fixed;
    ModMenu inside;

    ModBlock(LoadedMod mod, String path) {
        this.mod = mod;
        this.path = path;
        this.name = LoadedMod.title(path);
        textures.put("all", mod.files.resolve(path + ".png"));
    }

    private ModBlock base() {
        Object like = set.get("like");
        if (like == null || like.toString().startsWith("minecraft:")) return null;
        return mod.named.get(like.toString().substring(like.toString().indexOf(':') + 1));
    }

    void forget(String what) {
        set.remove(what);
    }

    boolean has(String what) {
        return set.containsKey(what);
    }

    @SuppressWarnings("unchecked")
    <T> T get(String what) {
        boolean ours = has(what) || !FEEL.contains(what) || what.equals("tool level") && has("tool") || what.equals("hardness") && has("unbreakable") || what.equals("unbreakable") && has("hardness");
        ModBlock base = ours ? null : base();
        return (T) (base == null ? set.get(what) : base.get(what));
    }

    String like() {
        ModBlock base = base();
        return base == null ? (String) set.get("like") : base.like();
    }

    String shape() {
        return (String) (fixed == null ? set : fixed).getOrDefault("shape", "cube");
    }

    @SuppressWarnings("unchecked")
    List<String> states() {
        return (List<String>) (fixed == null ? set : fixed).getOrDefault("states", List.of());
    }

    int glow(String state, int otherwise) {
        Integer all = get("light");
        return lights.getOrDefault(state, all == null ? otherwise : all);
    }

    int power(String state) {
        Integer all = get("power");
        return powers.getOrDefault(state, all == null ? 0 : all);
    }

    boolean powers() {
        return has("power") || !powers.isEmpty();
    }

    boolean front() {
        return fixed == null ? front != null : fixed("front");
    }

    boolean fixed(String what) {
        return fixed == null ? get(what) != null : fixed.get(what) != null;
    }

    Map<String, Object> settings() {
        Map<String, Object> all = felt();
        String shape = (String) set.getOrDefault("shape", "cube");
        if (Kinds.SOLID.contains(shape) && Blocks.clear(this)) all.put(CLEAR, true);
        if (Blocks.picky(this)) all.put("tool", get("tool") != null);
        if (Kinds.SETS.contains(shape)) all.put("wood", Blocks.wood(this));
        return all;
    }

    private Map<String, Object> felt() {
        Map<String, Object> all = new LinkedHashMap<>();
        all.put("like", like());
        all.put("hardness", get("hardness"));
        all.put("light", get("light"));
        all.put("sound", get("sound"));
        all.put("tool level", get("tool level") != null);
        if (!"cube".equals(set.getOrDefault("shape", "cube"))) all.put("shape", set.get("shape"));
        for (String what : ONCE) if (get(what) != null) all.put(what, get(what));
        if (front != null) all.put("front", true);
        lights.forEach((state, level) -> all.put("light of " + state, level));
        return all;
    }

    String hash() {
        StringBuilder all = new StringBuilder(path).append(use.isEmpty()).append((String) get("tool"));
        if (get("fuel") != null) all.append("fuel").append((Integer) get("fuel"));
        felt().forEach((name, value) -> all.append(name).append(value));
        for (String what : SEEN) if (get(what) != null) all.append(what).append((Object) get(what));
        if (!powers.isEmpty()) all.append("powers").append(powers);
        if (has("slots")) all.append("slots");
        return all.toString();
    }

    static Path named(Path file, String more) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return file.resolveSibling((dot < 0 ? name : name.substring(0, dot)) + "_" + more + ".png");
    }

    private Path first() {
        return textures.values().iterator().next();
    }

    private boolean drawn() {
        return has("texture") || Files.isRegularFile(first());
    }

    boolean borrows() {
        return !drawn() && base() != null;
    }

    private Map<String, Path> sides() {
        return borrows() ? base().sides() : textures;
    }

    Map<String, Path> pictures() {
        Map<String, Path> all = new LinkedHashMap<>(sides());
        if (front != null && front()) all.put("front", front);
        return all;
    }

    private Path facing(String state) {
        return Files.isRegularFile(named(front, state)) ? named(front, state) : front;
    }

    Path wanted(String state) {
        return named(borrows() ? first() : pictures().values().iterator().next(), state);
    }

    Map<String, Path> pictures(String state) {
        Map<String, Path> all = pictures();
        if (!states().contains(state) || state.equals(states().get(0))) return all;
        if (borrows() && Files.isRegularFile(wanted(state))) {
            Map<String, Path> own = new LinkedHashMap<>(Map.of("all", wanted(state)));
            if (all.containsKey("front")) own.put("front", facing(state));
            return own;
        }
        all.replaceAll((side, file) -> Files.isRegularFile(named(file, state)) ? named(file, state) : file);
        return all;
    }

    boolean plain(String state) {
        return !state.equals(states().get(0)) && !lights.containsKey(state) && !powers.containsKey(state) && pictures(state).equals(pictures());
    }

    List<Path> stages() {
        List<Path> all = new ArrayList<>();
        while (all.size() < STAGES && Files.isRegularFile(named(first(), "" + all.size()))) all.add(named(first(), "" + all.size()));
        return all;
    }

    Path icon() {
        for (Path file : List.of(mod.files.resolve(path + "_item.png"), named(first(), "item"))) if (Files.isRegularFile(file) && mod.items.stream().noneMatch(item -> item.texture.equals(file))) return file;
        return shape().equals("crop") && Files.isRegularFile(first()) ? first() : null;
    }

    Set<Path> files() {
        Set<Path> all = new LinkedHashSet<>(textures.values());
        if (front != null) all.add(front);
        ModBlock base = base();
        if (base != null) all.addAll(base.files());
        for (Path file : List.copyOf(all)) for (String state : states()) all.add(named(file, state));
        for (int stage = 0; stage < STAGES; stage++) all.add(named(first(), "" + stage));
        all.add(named(first(), "item"));
        all.add(mod.files.resolve(path + "_item.png"));
        return all;
    }

    void quiet() {
        for (List<?> runs : List.of(use, place, remove, power, step, every)) runs.clear();
        powers.clear();
        for (String what : List.of("power", "falls")) set.remove(what);
    }

    boolean clear() {
        Set<Path> all = new LinkedHashSet<>(pictures().values());
        for (String state : states()) all.addAll(pictures(state).values());
        return all.stream().anyMatch(file -> Picture.read(file).clear());
    }

    static final List<String> SOUNDS = List.of("break", "place", "step", "hit", "fall");
    static final int MOST_DROPS = 99, MOST_XP = 1000;

    void check() {
        String shape = (String) set.getOrDefault("shape", "cube");
        String like = (String) set.get("like");
        if (like != null && !like.startsWith("minecraft:")) {
            need("like", base() != null, "can't be like " + like + ", this mod has no block called that");
            Set<ModBlock> seen = new HashSet<>();
            for (ModBlock one = base(); one != null && seen.add(one); one = one.base()) need("like", one != this, "can't be like " + like + ", that one is like " + path + " already");
        }
        only("states", !STIFF.contains(shape), shape, "");
        only("front", shape.equals("cube"), shape, ", only full blocks can");
        only("falls", LOOSE.contains(shape), shape, "");
        for (String what : List.of("slippery", "bouncy")) {
            only(what, FLOOR.contains(shape), shape, "");
            need(what, !has("walkThrough"), "can't have " + what + "() and walkThrough(), there's nothing to stand on");
        }
        need("walkThrough", !OPEN.contains(shape), "doesn't need walkThrough() with shape(\"" + shape + "\"), you can already walk through it");
        only("walkThrough", SOLID.contains(shape) || OPEN.contains(shape), shape, "");
        only("silkTouch", !shape.equals("crop"), shape, "");
        need("grows on", Kinds.PLANTS.contains(shape), "needs shape(\"plant\"), shape(\"tall_plant\") or shape(\"crop\") for growsOn()");
        need("sides", !FLAT.contains(shape), "has only one picture with shape(\"" + shape + "\"), use texture(\"" + path + ".png\")");
        need("fortune", !shape.equals("crop"), "doesn't need fortune() with shape(\"crop\"), crops already have it");
        need("fortune", !drops.isEmpty(), "needs drops() for fortune(), without it the block drops itself");
        need("name", !has("slots") || name != null, "needs a name for its slots(), this one is null");
        if (has("slots")) inside = get("slots") instanceof ModMenu menu ? menu : ModMenu.chest(mod, name, get("slots"));
        need("slots", inside == null || inside.slots() > 0, "can't keep anything, its menu has no slot()");
        need("unbreakable", !has("hardness"), "can't have both unbreakable() and hardness()");
        need("unbreakable", !has("tool"), "can't have both unbreakable() and tool()");
        List<String> gives = new ArrayList<>(List.of("power"));
        powers.keySet().forEach(state -> gives.add("power of " + state));
        for (String what : gives) need(what, !shape.equals("button") && !shape.equals("pressure_plate"), "doesn't need power() with shape(\"" + shape + "\"), it already gives power");
        for (String state : lights.keySet()) known("light of " + state, state);
        for (String state : powers.keySet()) known("power of " + state, state);
    }

    private void known(String what, String state) {
        List<String> states = get("states");
        need(what, states != null, "has no states, add states(\"off\", \"" + (state.equals("off") ? "on" : state) + "\")");
        need(what, states == null || states.contains(state), "has no state called " + state + ", only " + list(states));
    }

    static String list(Collection<String> names) {
        if (names == null) return "";
        List<String> all = List.copyOf(names);
        return all.size() < 2 ? String.join("", all) : String.join(", ", all.subList(0, all.size() - 1)) + " and " + all.get(all.size() - 1);
    }

    private void only(String what, boolean fine, String shape, String more) {
        need(what, fine, "can't have " + what + "() with shape(\"" + shape + "\")" + more);
    }

    private void need(String what, boolean fine, String why) {
        if (fine || !lines.containsKey(what)) return;
        IllegalArgumentException error = new IllegalArgumentException(id() + " " + why);
        error.setStackTrace(lines.get(what));
        throw error;
    }

    private CustomBlock changed(String what) {
        mod.onlyWhileLoading("change " + id());
        lines.put(what, new Throwable().getStackTrace());
        return this;
    }

    private CustomBlock set(String what, Object value) {
        changed(what);
        set.put(what, value);
        return this;
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof Spot spot && spot.id().equals(id());
    }

    @Override
    public int hashCode() {
        return id().hashCode();
    }

    @Override
    public String id() {
        return mod.id + ":" + path;
    }

    @Override
    public CustomBlock name(String name) {
        changed("name");
        this.name = name;
        return this;
    }

    @Override
    public CustomBlock texture(String file) {
        set("texture", true);
        lines.remove("sides");
        textures.clear();
        textures.put("all", mod.files.resolve(file));
        return this;
    }

    @Override
    public CustomBlock texture(String top, String sides, String bottom) {
        set("texture", true);
        changed("sides");
        textures.clear();
        textures.put("top", mod.files.resolve(top));
        textures.put("side", mod.files.resolve(sides));
        textures.put("bottom", mod.files.resolve(bottom));
        return this;
    }

    @Override
    public CustomBlock front(String file) {
        changed("front");
        front = mod.files.resolve(file);
        return this;
    }

    @Override
    public CustomBlock shape(String shape) {
        if (!Kinds.ALL.contains(shape)) throw new IllegalArgumentException("shape has to be one of " + String.join(", ", Kinds.ALL) + ", not " + shape);
        return set("shape", shape);
    }

    @Override
    public CustomBlock like(String block) {
        String full = ModRecipe.full(block);
        if (!full.startsWith("minecraft:") && !full.startsWith(mod.id + ":")) throw new IllegalArgumentException("like() only takes minecraft's blocks and your own, not " + block);
        return set("like", full);
    }

    @Override
    public CustomBlock hardness(double hardness) {
        if (!(hardness >= 0)) throw new IllegalArgumentException("hardness can't be " + hardness + (hardness == -1 ? ", use unbreakable()" : ""));
        return set("hardness", (float) hardness);
    }

    @Override
    public CustomBlock unbreakable() {
        return set("unbreakable", true);
    }

    @Override
    public CustomBlock tool(String tool) {
        if (!TOOLS.contains(tool)) throw new IllegalArgumentException("tool has to be one of " + String.join(", ", TOOLS) + ", not " + tool);
        set.remove("tool level");
        return set("tool", tool);
    }

    @Override
    public CustomBlock tool(String tool, String level) {
        if (!LEVELS.contains(level)) throw new IllegalArgumentException("tool level has to be one of " + String.join(", ", LEVELS) + ", not " + level);
        tool(tool);
        return set("tool level", level);
    }

    @Override
    public CustomBlock light(int level) {
        return set("light", (int) ModItem.within("light", level, 0, 15));
    }

    @Override
    public CustomBlock light(String state, int level) {
        changed("light of " + state);
        lights.put(state, (int) ModItem.within("light", level, 0, 15));
        return this;
    }

    @Override
    public CustomBlock power(int level) {
        return set("power", (int) ModItem.within("power", level, 0, 15));
    }

    @Override
    public CustomBlock power(String state, int level) {
        changed("power of " + state);
        powers.put(state, (int) ModItem.within("power", level, 0, 15));
        return this;
    }

    @Override
    public CustomBlock fuel(double items) {
        return set("fuel", ModItem.ticks(items));
    }

    @Override
    public CustomBlock sound(String sound) {
        if (Noises.own(sound)) return sound("break", sound).sound("place", sound);
        Noises.check(mod, sound);
        return set("sound", ModRecipe.full(sound));
    }

    @Override
    public CustomBlock drops(String item, int least, int most) {
        changed("drops");
        if (least == most && least < 1) throw new IllegalArgumentException("can't drop " + least + " of " + item);
        int[] count = range("drops", least, most, 1, least == most ? most : MOST_DROPS);
        drops.add(new Drop(ModRecipe.full(item), count[0], count[1]));
        return this;
    }

    static int[] range(String what, int least, int most, int smallest, int biggest) {
        if (least > most) throw new IllegalArgumentException(what + " goes from the least to the most, not from " + least + " to " + most);
        if (least < 0 || most < smallest || most > biggest) throw new IllegalArgumentException(what + " can be " + smallest + " to " + biggest + ", not " + (least == most ? least : least + " to " + most));
        return new int[] {least, most};
    }

    @Override
    public CustomBlock fortune() {
        return set("fortune", true);
    }

    @Override
    public CustomBlock xp(int least, int most) {
        return set("xp", range("xp", least, most, 0, MOST_XP));
    }

    @Override
    public CustomBlock slots(int size) {
        return set("slots", ModMenu.size(size));
    }

    @Override
    public CustomBlock slots(Menu menu) {
        return set("slots", ModItem.given(menu, "slots() got null instead of a menu, make the menu first"));
    }

    @Override
    public CustomBlock sound(String when, String sound) {
        if (!SOUNDS.contains(when)) throw new IllegalArgumentException("a block's sound has to be one of " + String.join(", ", SOUNDS) + ", not " + when);
        Noises.check(mod, sound);
        sounds.put(when, sound);
        return changed("sound " + when);
    }

    Map<String, String> noises() {
        ModBlock base = has("sound") ? null : base();
        if (base == null) return sounds;
        Map<String, String> all = new TreeMap<>(base.noises());
        all.putAll(sounds);
        return all;
    }

    @Override
    public CustomBlock silkTouch() {
        return set("silkTouch", true);
    }

    @Override
    public CustomBlock falls() {
        return set("falls", true);
    }

    @Override
    public CustomBlock slippery() {
        return set("slippery", true);
    }

    @Override
    public CustomBlock bouncy() {
        return set("bouncy", true);
    }

    @Override
    public CustomBlock walkThrough() {
        return set("walkThrough", true);
    }

    @Override
    public CustomBlock growsOn(String... blocks) {
        List<String> all = new ArrayList<>(has("grows on") ? get("grows on") : List.of());
        for (String block : blocks) all.add(ModRecipe.full(block));
        return set("grows on", all);
    }

    @Override
    public CustomBlock states(String... names) {
        List<String> all = List.of(names);
        if (all.size() < 2) throw new IllegalArgumentException("states() needs at least two names, like states(\"off\", \"on\")");
        if (all.size() > MOST_STATES) throw new IllegalArgumentException("a block can have " + MOST_STATES + " states, not " + all.size());
        for (String name : all) {
            if (!name.matches("[a-z0-9_]+")) throw new IllegalArgumentException("state name \"" + name + "\" can only use a-z, 0-9 and _");
            if (name.equals("item")) throw new IllegalArgumentException("a state can't be called item, " + path + "_item.png is the picture in the inventory");
            if (all.indexOf(name) != all.lastIndexOf(name)) throw new IllegalArgumentException("states() has " + name + " twice");
        }
        return set("states", all);
    }

    @Override
    public CustomBlock onUse(Consumer<BlockUse> run) {
        use.add(run);
        return this;
    }

    @Override
    public CustomBlock onPlace(Consumer<BlockPlace> run) {
        place.add(run);
        return this;
    }

    @Override
    public CustomBlock onRemove(Consumer<BlockEvent> run) {
        remove.add(run);
        return this;
    }

    @Override
    public CustomBlock onStep(Consumer<BlockStep> run) {
        step.add(new Beat<>(0, run));
        return this;
    }

    @Override
    public CustomBlock onStep(double seconds, Consumer<BlockStep> run) {
        step.add(new Beat<>(ticks("onStep", seconds), run));
        return this;
    }

    @Override
    public CustomBlock onPower(Consumer<BlockEvent> run) {
        power.add(run);
        return this;
    }

    @Override
    public CustomBlock every(double seconds, Consumer<BlockEvent> run) {
        every.add(new Beat<>(ticks("every", seconds), run));
        return this;
    }

    private static int ticks(String what, double seconds) {
        return (int) Math.round(ModItem.within(what + " seconds", seconds, 0.05, 1_000_000) * 20);
    }
}
