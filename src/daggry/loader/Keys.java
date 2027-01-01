package daggry.loader;

import daggry.api.KeyUse;
import daggry.api.Player;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

final class Keys {
    private static final Map<ModKey, KeyMapping> made = new LinkedHashMap<>();
    private static boolean told;

    static KeyMapping[] add(KeyMapping[] keys) {
        for (LoadedMod mod : Mods.all) {
            if (mod.keys.isEmpty()) continue;
            KeyMapping.Category group = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(mod.id, "keys"));
            for (ModKey key : mod.keys) {
                InputConstants.Key button = button(key);
                made.put(key, new KeyMapping(key.label(), button.getType(), button.getValue(), group));
            }
        }
        if (made.isEmpty()) return keys;
        KeyMapping[] all = Arrays.copyOf(keys, keys.length + made.size());
        int at = keys.length;
        for (KeyMapping key : made.values()) all[at++] = key;
        return all;
    }

    private static InputConstants.Key button(ModKey key) {
        String name = key.key.replace(' ', '.');
        try {
            return InputConstants.getKey(name.startsWith("mouse.") ? "key." + name : "key.keyboard." + name);
        } catch (IllegalArgumentException error) {
            Log.bad(key.mod.id + ": no key called \"" + key.key + "\", " + key.name + " has no key until you pick one in Controls", null);
            return InputConstants.UNKNOWN;
        }
    }

    static void check() {
        made.forEach((key, button) -> {
            while (button.consumeClick()) press(key);
        });
    }

    private static void press(ModKey first) {
        Minecraft game = Minecraft.getInstance();
        LoadedMod mod = Mods.byId(first.mod.id);
        ModKey key = mod == null ? null : mod.keys.stream().filter(k -> k.path.equals(first.path)).findFirst().orElse(null);
        if (key == null || key.run == null || key.mod.off || game.player == null) return;
        var server = game.getSingleplayerServer();
        if (server == null) {
            if (!told) game.player.sendSystemMessage(Component.literal("keys from mods only work in your own worlds"));
            told = true;
            return;
        }
        var id = game.player.getUUID();
        server.execute(() -> {
            var player = server.getPlayerList().getPlayer(id);
            if (player != null) key.mod.run("when the " + key.path + " key was pressed", () -> key.run.accept(new Use(new Person(key.mod, player))));
        });
    }

    private record Use(Player player) implements KeyUse {}
}
