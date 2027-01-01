package daggry.loader;

import daggry.api.BlockUse;
import daggry.api.CustomBlock;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

final class ModBlock implements CustomBlock {
    record Drop(String item, int count) {}

    static final List<String> TOOLS = List.of("pickaxe", "axe", "shovel", "hoe");
    static final List<String> LEVELS = List.of("wood", "stone", "iron", "diamond");

    final LoadedMod mod;
    final String path;
    final Map<String, Path> textures = new LinkedHashMap<>();
    final List<Drop> drops = new ArrayList<>();
    final List<Consumer<BlockUse>> use = new CopyOnWriteArrayList<>();
    String name;
    String like;
    Float hardness;
    Integer light;
    Integer fuel;
    String sound;
    String tool;
    String level;
    Map<String, Object> fixed;

    ModBlock(LoadedMod mod, String path) {
        this.mod = mod;
        this.path = path;
        this.name = LoadedMod.title(path);
        textures.put("all", mod.files.resolve(path + ".png"));
    }

    Map<String, Object> settings() {
        Map<String, Object> all = new LinkedHashMap<>();
        all.put("like", like);
        all.put("hardness", hardness);
        all.put("light", light);
        all.put("sound", sound);
        all.put("tool level", level != null);
        return all;
    }

    @Override
    public String id() {
        return mod.id + ":" + path;
    }

    private void changing() {
        mod.onlyWhileLoading("change " + id());
    }

    @Override
    public CustomBlock name(String name) {
        changing();
        this.name = name;
        return this;
    }

    @Override
    public CustomBlock texture(String file) {
        changing();
        textures.clear();
        textures.put("all", mod.files.resolve(file));
        return this;
    }

    @Override
    public CustomBlock texture(String top, String sides, String bottom) {
        changing();
        textures.clear();
        textures.put("top", mod.files.resolve(top));
        textures.put("side", mod.files.resolve(sides));
        textures.put("bottom", mod.files.resolve(bottom));
        return this;
    }

    @Override
    public CustomBlock like(String block) {
        changing();
        String full = ModRecipe.full(block);
        if (!full.startsWith("minecraft:")) throw new IllegalArgumentException("like() only takes minecraft's own blocks, not " + block);
        like = full;
        return this;
    }

    @Override
    public CustomBlock hardness(double hardness) {
        changing();
        if (!(hardness >= 0)) throw new IllegalArgumentException("hardness can't be " + hardness);
        this.hardness = (float) hardness;
        return this;
    }

    @Override
    public CustomBlock tool(String tool) {
        changing();
        if (!TOOLS.contains(tool)) throw new IllegalArgumentException("tool has to be one of " + String.join(", ", TOOLS) + ", not " + tool);
        this.tool = tool;
        this.level = null;
        return this;
    }

    @Override
    public CustomBlock tool(String tool, String level) {
        if (!LEVELS.contains(level)) throw new IllegalArgumentException("tool level has to be one of " + String.join(", ", LEVELS) + ", not " + level);
        tool(tool);
        this.level = level;
        return this;
    }

    @Override
    public CustomBlock light(int level) {
        changing();
        if (level < 0 || level > 15) throw new IllegalArgumentException("light has to be 0 to 15, not " + level);
        light = level;
        return this;
    }

    @Override
    public CustomBlock fuel(double items) {
        changing();
        fuel = ModItem.ticks(items);
        return this;
    }

    @Override
    public CustomBlock sound(String sound) {
        changing();
        this.sound = ModRecipe.full(sound);
        return this;
    }

    @Override
    public CustomBlock drops(String item, int count) {
        changing();
        if (count < 1) throw new IllegalArgumentException("can't drop " + count + " of " + item);
        drops.add(new Drop(ModRecipe.full(item), count));
        return this;
    }

    @Override
    public CustomBlock onUse(Consumer<BlockUse> run) {
        use.add(run);
        return this;
    }
}
