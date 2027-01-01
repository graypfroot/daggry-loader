package daggry.loader;

import com.mojang.brigadier.CommandDispatcher;

import net.minecraft.CrashReport;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.SolidDebugger;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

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
        Live.open(server);
    }

    public static void worldSaving() {
        Saves.save();
    }

    public static void worldClosed() {
        Live.close();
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

    public static void tick() {
        Events.tick();
    }

    public static void died(LivingEntity entity, DamageSource from) {
        Events.died(entity, from);
    }

    public static float hurt(LivingEntity entity, ServerLevel level, DamageSource from, float damage) {
        return Events.hurt(entity, from, damage);
    }

    public static void joined(PlayerList list, Connection connection, ServerPlayer player, CommonListenerCookie cookie) {
        Events.joined(player);
    }

    public static void left(PlayerList list, ServerPlayer player) {
        Events.left(player);
    }

    public static void respawned(ServerPlayer player, boolean alive) {
        if (!alive) Events.respawned(player);
    }

    public static boolean said(ServerGamePacketListenerImpl connection, PlayerChatMessage message) {
        return Events.said(connection.player, message.signedContent());
    }

    public static void placed(Block block, Level level, BlockPos pos, BlockState state, LivingEntity by, ItemStack stack) {
        block.setPlacedBy(level, pos, state, by, stack);
        Events.placed(block, level, pos, by);
    }

    public static InteractionResult clicked(ServerPlayerGameMode mode, ServerPlayer player, Level level, ItemStack stack, InteractionHand hand, BlockHitResult hit) {
        return Events.clicked(player, level, hand, hit) ? InteractionResult.FAIL : null;
    }

    public static InteractionResult used(ServerPlayerGameMode mode, ServerPlayer player, Level level, ItemStack stack, InteractionHand hand) {
        return Events.used(player) ? InteractionResult.FAIL : null;
    }

    public static InteractionResult touched(Player player, Entity entity, InteractionHand hand, Vec3 where) {
        return Events.touched(player, entity, hand) ? InteractionResult.FAIL : null;
    }

    public static BlockState blockBreak(Block block, Level level, BlockPos pos, BlockState state, Player player) {
        return Events.mined(block, level, pos, player) ? null : block.playerWillDestroy(level, pos, state, player);
    }
}
