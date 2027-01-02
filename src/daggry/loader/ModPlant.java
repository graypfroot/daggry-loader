package daggry.loader;

import daggry.api.Plant;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class ModPlant implements Plant {
    private static final Set<String> STANDING = Set.of("cube", "pillar", "plant", "tall_plant");
    static final int MOST = 64;

    final LoadedMod mod;
    final String block;
    final int number;
    final StackTraceElement[] line = new Throwable().getStackTrace();
    private final List<String> in = new ArrayList<>();
    int size = 8;
    double count = 0.25;
    Integer low, high;

    ModPlant(LoadedMod mod, String block, int number) {
        this.mod = mod;
        this.block = ModRecipe.full(block);
        this.number = number;
    }

    static void order(int lowest, int highest) {
        for (int one : new int[] {lowest, highest}) ModItem.within("height", one, ModOre.LOW, ModOre.HIGH);
        if (lowest > highest) throw new IllegalArgumentException("height goes from the lowest to the highest, not from " + lowest + " to " + highest);
    }

    List<String> in() {
        return in.isEmpty() ? ModOre.places() : in;
    }

    void check() {
        ModBlock ours = ModOre.ours(mod, block, line);
        if (ours != null && !STANDING.contains(ours.shape())) throw ModOre.wrong(block + " can't grow somewhere with shape(\"" + ours.shape() + "\"), only " + ModBlock.list(List.of("plant", "tall_plant", "pillar", "cube")), line);
    }

    private ModPlant change() {
        mod.onlyWhileLoading("change where " + block + " grows");
        return this;
    }

    @Override
    public ModPlant size(int plants) {
        size = (int) ModItem.within("size", plants, 1, MOST);
        return change();
    }

    @Override
    public ModPlant perChunk(double patches) {
        count = ModItem.within("perChunk", patches, 0, ModOre.MOST);
        return change();
    }

    @Override
    public ModPlant height(int lowest, int highest) {
        order(lowest, highest);
        low = lowest;
        high = highest;
        return change();
    }

    @Override
    public ModPlant in(String... where) {
        in.addAll(ModOre.places(where));
        return change();
    }

    @Override
    public String toString() {
        return block + " in " + in() + " " + size + " plants, " + count + " a chunk" + (low == null ? "" : ", " + low + " to " + high);
    }
}
