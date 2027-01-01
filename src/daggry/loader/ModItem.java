package daggry.loader;

import daggry.api.Item;
import daggry.api.ItemUse;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

final class ModItem implements Item {
    final LoadedMod mod;
    final String path;
    final List<Consumer<ItemUse>> use = new CopyOnWriteArrayList<>();
    String name;
    int stackSize = 64;
    Path texture;
    Map<String, Object> fixed;

    ModItem(LoadedMod mod, String path) {
        this.mod = mod;
        this.path = path;
        this.texture = mod.files.resolve(path + ".png");
        this.name = LoadedMod.title(path);
    }

    Map<String, Object> settings() {
        return Map.of("stack size", stackSize);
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
        mod.onlyWhileLoading("change " + id());
        if (size < 1 || size > 99) throw new IllegalArgumentException("stack size has to be 1 to 99, not " + size);
        stackSize = size;
        return this;
    }

    @Override
    public Item texture(String file) {
        mod.onlyWhileLoading("change " + id());
        texture = mod.files.resolve(file);
        return this;
    }

    @Override
    public Item onUse(Consumer<ItemUse> run) {
        use.add(run);
        return this;
    }
}
