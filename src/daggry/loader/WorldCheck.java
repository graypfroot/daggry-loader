package daggry.loader;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.BackupConfirmScreen;
import net.minecraft.client.gui.screens.worldselection.EditWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;

import java.lang.reflect.Method;
import java.util.Map;

final class WorldCheck {
    private static final LevelResource LIST = new LevelResource("daggry.txt");
    private static LevelStorageAccess allowed;

    static boolean hold(WorldOpenFlows opener, LevelStorageAccess world, Runnable back) {
        if (allowed == world) {
            allowed = null;
            return false;
        }
        Map<String, int[]> missing = Worlds.missing(world.getLevelPath(LIST));
        if (Worlds.safe(missing)) return false;
        Log.bad("world \"" + world.getLevelId() + "\" uses mods that are missing: " + String.join(", ", missing.keySet()), null);
        Minecraft game = Minecraft.getInstance();
        Runnable cancel = () -> {
            world.safeClose();
            back.run();
        };
        game.gui.setScreen(new BackupConfirmScreen(cancel, (backup, erase) ->
            EditWorldScreen.conditionallyMakeBackupAndShowToast(backup, world).thenAcceptAsync(saved -> {
                if (backup && !saved) cancel.run();
                else open(opener, world, back, cancel);
            }, game),
            Component.literal("Some mods this world uses are missing"), Component.literal(Worlds.text(missing)), false));
        return true;
    }

    private static void open(WorldOpenFlows opener, LevelStorageAccess world, Runnable back, Runnable cancel) {
        try {
            Method load = WorldOpenFlows.class.getDeclaredMethod("openWorldLoadLevelData", LevelStorageAccess.class, Runnable.class);
            load.setAccessible(true);
            allowed = world;
            load.invoke(opener, world, back);
        } catch (ReflectiveOperationException error) {
            allowed = null;
            Log.bad("couldn't open the world", error);
            cancel.run();
        }
    }
}
