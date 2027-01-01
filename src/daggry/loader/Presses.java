package daggry.loader;

import daggry.api.KeyUse;
import daggry.api.Player;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

final class Presses {
    private record Use(Player player) implements KeyUse {}

    static void run(ServerPlayer player, String id, String path) {
        LoadedMod mod = Mods.byId(id);
        ModKey key = mod == null || mod.off ? null : mod.keys.stream().filter(k -> k.path.equals(path)).findFirst().orElse(null);
        if (key == null || key.run == null) return;
        if (key.cheats && !Bits.op(player)) {
            player.sendSystemMessage(Component.literal("you need cheats for that"));
            return;
        }
        mod.run("when the " + path + " key was pressed", () -> key.run.accept(new Use(new Person(mod, player))), true);
    }
}
