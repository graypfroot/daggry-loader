package daggry.loader;

import daggry.api.Ore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

final class ModOre implements Ore {
    record Vein(int size, double count, int low, int high, int most, float air, boolean loose) {
        static Vein even(int size, double count, int low, int high, double air) {
            return new Vein(size, count, low, high, Integer.MIN_VALUE, (float) air, false);
        }

        static Vein peak(int size, double count, int low, int high, int most, double air) {
            return new Vein(size, count, low, high, most, (float) air, false);
        }

        static Vein loose(int size, double count, int low, int high, int most) {
            return new Vein(size, count, low, high, most, 1, true);
        }
    }

    record Kind(List<String> in, String nether, List<Vein> veins) {}

    private static final Set<String> LOOSE = Set.of("plant", "tall_plant", "crop", "door", "carpet", "button", "pressure_plate", "ladder", "torch");
    static final int BIGGEST = 600, MOST = 256, LOW = -2048, HIGH = 2047;
    private static final int SIZE = 6, COUNT = 8, TOP = 64;
    private static final double[][] SIZES = {{2, 4}, {4, 6}, {5.6, 8}, {8.5, 10}, {12, 12}, {15.5, 14}, {20, 16}, {33, 20}, {51, 24}, {74, 28}, {112, 33}, {190, 40}, {345, 50}, {690, 64}};
    private static final String NETHERRACK = "minecraft:netherrack", NETHER_STONE = "#minecraft:base_stone_nether";
    private static final boolean MEDIUM = ModOre.class.getResource("/data/minecraft/worldgen/placed_feature/ore_diamond_medium.json") != null;
    private static final List<String> OVERWORLD = List.of("minecraft:overworld"), NETHER = List.of("minecraft:the_nether");
    private static final Map<String, Kind> KNOWN = new TreeMap<>(Map.ofEntries(
        Map.entry("coal_ore", new Kind(OVERWORLD, NETHER_STONE, List.of(Vein.even(17, 30, 136, 319, 0), Vein.peak(17, 20, 0, 192, 96, 0.5)))),
        Map.entry("copper_ore", new Kind(OVERWORLD, NETHER_STONE, List.of(Vein.peak(10, 16, -16, 112, 48, 0)))),
        Map.entry("iron_ore", new Kind(OVERWORLD, NETHER_STONE, List.of(Vein.peak(9, 90, 80, 384, 232, 0), Vein.peak(9, 10, -24, 56, 16, 0), Vein.even(4, 10, -64, 72, 0)))),
        Map.entry("gold_ore", new Kind(OVERWORLD, NETHER_STONE, List.of(Vein.peak(9, 4, -64, 32, -16, 0.5), Vein.even(9, 0.5, -64, -48, 0.5)))),
        Map.entry("redstone_ore", new Kind(OVERWORLD, NETHER_STONE, List.of(Vein.even(8, 4, -64, 15, 0), Vein.peak(8, 4, -64, -32, -64, 0)))),
        Map.entry("lapis_ore", new Kind(OVERWORLD, NETHER_STONE, List.of(Vein.peak(7, 2, -32, 32, 0, 0), Vein.even(7, 4, -64, 64, 1)))),
        Map.entry("diamond_ore", new Kind(OVERWORLD, NETHER_STONE, List.of(Vein.peak(4, 3.5, -64, 16, -64, 0.5), Vein.even(8, MEDIUM ? 2 : 0, -64, -4, 0.5), Vein.peak(12, 1 / 18.0, -64, 16, -64, 0.7), Vein.peak(8, 2, -64, 16, -64, 1)))),
        Map.entry("emerald_ore", new Kind(List.of("#minecraft:is_mountain", "#minecraft:is_hill", "minecraft:grove"), NETHER_STONE, List.of(Vein.peak(3, 100, -16, 480, 232, 0)))),
        Map.entry("nether_quartz_ore", new Kind(NETHER, NETHERRACK, List.of(Vein.even(14, 16, 10, 117, 0)))),
        Map.entry("nether_gold_ore", new Kind(NETHER, NETHERRACK, List.of(Vein.even(10, 10, 10, 117, 0)))),
        Map.entry("ancient_debris", new Kind(NETHER, NETHER_STONE, List.of(Vein.loose(3, 1, 8, 24, 16), Vein.loose(2, 1, 8, 119, Integer.MIN_VALUE))))
    ));

    final LoadedMod mod;
    final String block;
    final int number;
    final StackTraceElement[] line = new Throwable().getStackTrace();
    private final List<String> in = new ArrayList<>();
    final List<String> replaces = new ArrayList<>();
    String deep;
    private Integer size, low, high, most;
    private Double count;
    private Kind like;

    ModOre(LoadedMod mod, String block, int number) {
        this.mod = mod;
        this.block = ModRecipe.full(block);
        this.number = number;
    }

    static List<String> places(String... where) {
        return where.length == 0 ? OVERWORLD : Arrays.stream(where).map(ModRecipe::full).toList();
    }

    static int shape(int blocks) {
        if (blocks < 2) return 0;
        int i = 1;
        while (i < SIZES.length - 1 && SIZES[i][0] < blocks) i++;
        double[] less = SIZES[i - 1], more = SIZES[i];
        return (int) Math.round(less[1] + (more[1] - less[1]) * (blocks - less[0]) / (more[0] - less[0]));
    }

    List<String> in() {
        return !in.isEmpty() ? in : like == null ? OVERWORLD : like.in;
    }

    String nether() {
        return like == null ? NETHER_STONE : like.nether;
    }

    List<Vein> veins() {
        List<Vein> base = like == null ? List.of(Vein.even(shape(SIZE), COUNT, LOW, TOP, 0)) : like.veins;
        double all = base.stream().mapToDouble(Vein::count).sum();
        return base.stream().map(one -> new Vein(size == null ? one.size : shape(size), count == null ? one.count : one.count * count / all,
            low == null ? one.low : low, high == null ? one.high : high, low == null ? one.most : most == null ? Integer.MIN_VALUE : most, one.air, one.loose && size == null)).toList();
    }

    private ModOre change() {
        mod.onlyWhileLoading("change where " + block + " is");
        return this;
    }

    @Override
    public ModOre like(String ore) {
        like = KNOWN.get(ore.startsWith("minecraft:") ? ore.substring(10) : ore);
        if (like == null) throw new IllegalArgumentException("an ore can be like " + ModBlock.list(KNOWN.keySet()) + ", not " + ore);
        return change();
    }

    @Override
    public ModOre size(int blocks) {
        size = (int) ModItem.within("size", blocks, 1, BIGGEST);
        return change();
    }

    @Override
    public ModOre perChunk(double veins) {
        count = ModItem.within("perChunk", veins, 0, MOST);
        return change();
    }

    @Override
    public ModOre height(int lowest, int highest) {
        height(lowest, highest, lowest);
        most = null;
        return this;
    }

    @Override
    public ModOre height(int lowest, int highest, int most) {
        ModPlant.order(lowest, highest);
        if (most < lowest || most > highest) throw new IllegalArgumentException("the height with the most has to be between " + lowest + " and " + highest + ", not " + most);
        low = lowest;
        high = highest;
        this.most = most;
        return change();
    }

    @Override
    public ModOre in(String... where) {
        in.addAll(places(where));
        return change();
    }

    @Override
    public ModOre deepslate(String block) {
        deep = ModRecipe.full(block);
        return change();
    }

    @Override
    public ModOre replaces(String... blocks) {
        for (String block : blocks) replaces.add(ModRecipe.full(block));
        return change();
    }

    void check() {
        for (String name : deep == null ? List.of(block) : List.of(block, deep)) {
            ModBlock ours = ours(mod, name, line);
            if (ours == null || !LOOSE.contains(ours.shape())) continue;
            throw wrong(name + " can't be an ore with shape(\"" + ours.shape() + "\")" + (Kinds.PLANTS.contains(ours.shape()) ? ", use game.plant" : ", it would fall off"), line);
        }
        for (String name : replaces) ours(mod, name, line);
        if (deep != null && !replaces.isEmpty()) throw wrong(block + " can't have both deepslate() and replaces(), use game.ore twice", line);
    }

    static ModBlock ours(LoadedMod mod, String name, StackTraceElement[] line) {
        if (!name.startsWith(mod.id + ":")) return null;
        ModBlock block = mod.named.get(name.substring(mod.id.length() + 1));
        if (block == null) throw wrong("this mod has no block called " + name.substring(mod.id.length() + 1), line);
        return block;
    }

    static IllegalArgumentException wrong(String why, StackTraceElement[] line) {
        IllegalArgumentException error = new IllegalArgumentException(why);
        error.setStackTrace(line);
        return error;
    }

    @Override
    public String toString() {
        return block + " in " + in() + " " + veins() + (deep == null ? "" : " deepslate " + deep) + (replaces.isEmpty() ? "" : " replaces " + replaces);
    }
}
