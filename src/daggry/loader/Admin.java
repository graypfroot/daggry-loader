package daggry.loader;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;

final class Admin {
    static boolean allowed(CommandSourceStack from) {
        return Mods.server() || allowed(from.getPlayer()) && Bits.own(from, from.getPlayer());
    }

    static boolean allowed(ServerPlayer player) {
        return Mods.server() || player != null && Bits.host(player);
    }

    static String list() {
        if (Mods.all.isEmpty()) return "no mods";
        return Mods.all.stream().map(mod -> mod.id + (mod.off ? " (off)" : mod.broke > 0 ? " (broke " + (mod.broke == 1 ? "once" : mod.broke + " times") + ")" : mod.half != null && mod.half.off ? " (client code off)" : "")).collect(Collectors.joining(", "));
    }

    static String errors() {
        return Errors.none() ? "no errors" : Errors.text();
    }

    static String on(String id) {
        LoadedMod mod = Mods.byId(id);
        if (mod == null) return "no mod called " + id;
        mod.back();
        Spots.reloaded();
        return mod.id + " is on";
    }

    static String settings() {
        String all = Mods.all.stream().filter(mod -> !Choices.shown(mod).isEmpty()).map(mod -> mod.id + ": " + Choices.shown(mod).stream().map(one -> one.name + " = " + now(one)).collect(Collectors.joining(", "))).collect(Collectors.joining("\n"));
        return all.isEmpty() ? "no mod has settings" : all;
    }

    static String settings(ServerPlayer player, String id) {
        LoadedMod mod = Mods.byId(id);
        if (mod == null) return "no mod called " + id;
        if (Choices.shown(mod).isEmpty()) return id + " has no settings";
        if (player != null && SettingsWindow.open(player, mod)) return null;
        return Choices.shown(mod).stream().map(one -> one.name + " = " + now(one) + "\n  " + String.join(" ", one.about) + (one.about.isEmpty() ? "" : ". ") + "normally " + one.normally(one.normal)).collect(Collectors.joining("\n"));
    }

    private static String now(ModSetting one) {
        String now = one.write(Choices.value(one));
        return now.isEmpty() ? "\"\"" : now;
    }

    static String setting(String id, String name, String value) {
        LoadedMod mod = Mods.byId(id);
        if (mod == null) return "no mod called " + id;
        ModSetting one = Choices.shown(mod).stream().filter(setting -> setting.name.equals(name)).findFirst().orElse(null);
        if (one == null) return id + " has no setting called " + name;
        String problem = Choices.change(mod, Map.of(one, value));
        return problem == null ? name + " is " + now(one) + " now" : problem;
    }

    static String reload() {
        if (Side.now.when() == Reload.When.LATER) return "not while you're on someone else's server";
        Collection<Path> changed = Reload.ask();
        if (changed.isEmpty()) return "nothing changed";
        return "reloading " + changed.stream().map(file -> file.getFileName().toString()).collect(Collectors.joining(", "));
    }
}
