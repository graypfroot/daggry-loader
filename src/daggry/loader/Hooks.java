package daggry.loader;

import daggry.api.BlockBreak;
import daggry.api.Player;

import com.mojang.brigadier.CommandDispatcher;

import net.minecraft.CrashReport;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.SolidDebugger;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public final class Hooks {
    public static void titleScreen(TitleScreen screen) {
        Errors.addButton(screen);
    }

    public static void started() {
        Errors.shown = true;
        for (LoadedMod mod : Mods.all)
            for (Runnable run : mod.start) mod.run("while the game was starting", run);
        Reload.watch();
    }

    public static void blocks() {
        Blocks.register();
    }

    public static void blocks(Runnable next) {
        blocks();
        SolidDebugger.runAndDump(next);
    }

    public static boolean openWorld(WorldOpenFlows opener, LevelStorageAccess world, Runnable back) {
        return Worlds.hold(opener, world, back);
    }

    public static void worldLoaded(MinecraftServer server) {
        Worlds.remember(server.getWorldPath(Worlds.LIST));
        Saves.open(server);
    }

    public static void worldSaving() {
        Saves.save();
    }

    public static void worldClosed() {
        Saves.close();
    }

    public static void commands(CommandDispatcher<CommandSourceStack> to) {
        Commands.register(to);
    }

    public static KeyMapping[] addKeys(KeyMapping[] keys) {
        return Keys.add(keys);
    }

    public static void checkKeys() {
        Keys.check();
    }

    public static boolean crashed(Minecraft game, CrashReport report) {
        return Crash.recover(game, report);
    }

    public static void items() {
        Items.register();
    }

    public static List<PackResources> packs(PackType type, List<PackResources> packs) {
        if (packs.isEmpty()) return packs;
        Pack ours = new Pack(type, packs);
        if (ours.files.isEmpty()) return packs;
        List<PackResources> all = new ArrayList<>(packs);
        all.add(1, ours);
        return all;
    }

    @SuppressWarnings("unchecked")
    public static void fillTab(CreativeModeTab tab) {
        Identifier id = BuiltInRegistries.CREATIVE_MODE_TAB.getKey(tab);
        var add = Identifier.withDefaultNamespace("ingredients").equals(id) ? Items.made
            : Identifier.withDefaultNamespace("building_blocks").equals(id) ? Items.blocks : List.<net.minecraft.world.item.Item>of();
        if (add.isEmpty()) return;
        try {
            for (String name : List.of("displayItems", "displayItemsSearchTab")) {
                Field field = CreativeModeTab.class.getDeclaredField(name);
                field.setAccessible(true);
                Collection<ItemStack> shown = (Collection<ItemStack>) field.get(tab);
                for (var item : add) shown.add(new ItemStack(item));
            }
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.bad("couldn't add items to the creative menu", error);
        }
    }

    public static void mined(Block block, Level level, BlockPos pos, net.minecraft.world.entity.player.Player player) {
        for (LoadedMod mod : Mods.all) {
            BlockBreak event = null;
            for (var run : mod.blockBreak) {
                if (event == null) event = new Break(level, pos.immutable(), BuiltInRegistries.BLOCK.getKey(block).toString(), new Person(mod, player));
                BlockBreak e = event;
                mod.run("when " + e.block().id() + " was mined", () -> run.accept(e));
            }
        }
    }

    public static BlockState blockBreak(Block block, Level level, BlockPos pos, BlockState state, net.minecraft.world.entity.player.Player player) {
        mined(block, level, pos, player);
        return block.playerWillDestroy(level, pos, state, player);
    }

    private record Break(Level level, BlockPos pos, String id, Player player) implements BlockBreak {
        @Override
        public daggry.api.Block block() {
            return () -> id;
        }

        @Override
        public void drop(String item, int count) {
            Items.each(item, count, stack -> Block.popResource(level, pos, stack));
        }
    }
}
