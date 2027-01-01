package daggry.loader;

import daggry.api.Key;
import daggry.api.KeyUse;

import java.util.function.Consumer;

final class ModKey implements Key {
    final LoadedMod mod;
    final String path;
    final String key;
    volatile Consumer<KeyUse> run;
    String name;
    volatile boolean cheats;

    ModKey(LoadedMod mod, String path, String key, Consumer<KeyUse> run) {
        this.mod = mod;
        this.path = path;
        this.key = key.strip().toLowerCase(java.util.Locale.ROOT);
        this.run = run;
        this.name = LoadedMod.title(path);
    }

    String label() {
        return "key." + mod.id + "." + path;
    }

    @Override
    public Key name(String name) {
        mod.onlyWhileLoading("name the " + path + " key");
        this.name = name;
        return this;
    }

    @Override
    public Key cheats() {
        mod.onlyWhileLoading("change the " + path + " key");
        cheats = true;
        return this;
    }
}
