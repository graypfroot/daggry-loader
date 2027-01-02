package daggry.loader;

import net.minecraft.commands.CommandSourceStack;

import java.nio.file.Path;
import java.util.Collection;
import java.util.stream.Collectors;

final class Admin {
    static boolean allowed(CommandSourceStack from) {
        return Mods.server() || from.getPlayer() != null && Bits.host(from.getPlayer());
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

    static String reload() {
        if (Side.now.when() == Reload.When.LATER) return "not while you're on someone else's server";
        Collection<Path> changed = Reload.ask();
        if (changed.isEmpty()) return "nothing changed";
        return "reloading " + changed.stream().map(file -> file.getFileName().toString()).collect(Collectors.joining(", "));
    }
}
