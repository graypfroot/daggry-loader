package daggry.loader;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;

import io.netty.channel.ChannelFutureListener;

import net.minecraft.advancements.predicates.ItemPredicate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentInitializers.PendingComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraft.network.protocol.login.custom.CustomQueryPayload;
import net.minecraft.network.protocol.login.custom.CustomQueryAnswerPayload;
import net.minecraft.network.protocol.login.ServerboundCustomQueryAnswerPacket;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.players.PlayerList;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.crafting.TransmuteRecipe;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.sounds.BlockSoundSet;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.SolidDebugger;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public final class Hooks {
    public static BlockSoundSet sounds(BlockBehaviour.BlockStateBase state, LevelReader level) {
        ModBlock block = state.getBlock() instanceof Body.Made made ? made.body().block : null;
        if (block == null || block.noises().isEmpty()) return null;
        BlockSoundSet normal = state.getSoundsAsHolder(level).map(Holder::value).orElse(BlockSoundSet.EMPTY);
        return new BlockSoundSet(normal.volume(), normal.pitch(), sound(block, "break", normal.breakSound()), sound(block, "step", normal.stepSound()), sound(block, "place", normal.placeSound()),
            sound(block, "hit", normal.hitSound()), sound(block, "fall", normal.fallSound()));
    }

    private static Optional<Holder<SoundEvent>> sound(ModBlock block, String event, Optional<Holder<SoundEvent>> normal) {
        SoundEvent ours = Noises.block(block, event);
        return ours == null ? normal : Optional.of(Holder.direct(ours));
    }

    public static void blocks() {
        Blocks.register();
    }

    public static void blocks(Runnable next) {
        blocks();
        SolidDebugger.runAndDump(next);
    }

    public static void worldLoaded(MinecraftServer server) {
        Worlds.remember(server.getWorldPath(LevelResource.ROOT).normalize().resolve("daggry.txt"));
        if (server.isDedicatedServer()) ServerSide.start(server);
        Saves.open(server);
        Live.open(server);
        Events.opened();
    }

    public static void worldSaving() {
        Saves.save();
    }

    public static void worldClosed() {
        Saves.close();
        Live.close();
    }

    public static void commands(CommandDispatcher<CommandSourceStack> to) {
        Commands.register(to);
    }

    public static void items() {
        Items.register();
    }

    public static void bound(PendingComponents<?> made) {
        if (made.key() == Registries.ITEM) Items.fill();
    }

    public static boolean is(ItemStack stack, Object item) {
        return Items.is(stack, item);
    }

    public static boolean matches(ItemPredicate wanted, ItemInstance tool) {
        if (wanted.test(tool)) return true;
        ItemStack like = tool instanceof ItemStack stack ? Items.asLiked(stack) : null;
        return like != null && like != tool && wanted.test(like);
    }

    public static ItemStack worn(ItemStackTemplate into, ItemStack from) {
        return Items.worn(into, from);
    }

    public static ItemStack upgraded(ItemStackTemplate into, ItemStack from) {
        return TransmuteRecipe.createWithOriginalComponents(into, worn(into, from));
    }

    public static List<PackResources> packs(PackType type, List<PackResources> packs) {
        if (packs.isEmpty()) return packs;
        Pack ours;
        try {
            ours = new Pack(type, packs);
        } catch (RuntimeException error) {
            Log.bad("couldn't put the mods' files together", error);
            return packs;
        }
        if (ours.files.isEmpty()) return packs;
        List<PackResources> all = new ArrayList<>(packs);
        all.add(1, ours);
        return all;
    }

    @SuppressWarnings("unchecked")
    public static void fillTab(CreativeModeTab tab) {
        try {
            List<Collection<ItemStack>> shown = new ArrayList<>();
            for (String name : List.of("displayItems", "displayItemsSearchTab")) {
                Field field = CreativeModeTab.class.getDeclaredField(name);
                field.setAccessible(true);
                shown.add((Collection<ItemStack>) field.get(tab));
            }
            Tabs.fill(tab, shown);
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

    public static boolean landed() {
        return Events.landed();
    }

    public static void joined(PlayerList list, Connection connection, ServerPlayer player, CommonListenerCookie cookie) {
        Events.joined(connection, player);
    }

    public static void left(PlayerList list, ServerPlayer player) {
        Events.left(player);
    }

    public static void respawned(ServerPlayer player, boolean alive) {
        if (!alive) Events.respawned(player);
    }

    public static void said(PlayerList list, PlayerChatMessage message, ServerPlayer player, ChatType.Bound how) {
        if (!Events.said(player, message.signedContent())) list.broadcastChatMessage(message, player, how);
    }

    public static void placed(Block block, Level level, BlockPos pos, BlockState state, LivingEntity by, ItemStack stack) {
        block.setPlacedBy(level, pos, state, by, stack);
        Events.placed(block, level, pos, by);
    }

    public static InteractionResult clicked(ServerPlayerGameMode mode, ServerPlayer player, Level level, ItemStack stack, InteractionHand hand, BlockHitResult hit) {
        return Events.clicked(player, level, hand, hit) ? InteractionResult.FAIL : null;
    }

    public static InteractionResult used(ServerPlayerGameMode mode, ServerPlayer player, Level level, ItemStack stack, InteractionHand hand) {
        return Events.used(player, stack) ? InteractionResult.FAIL : null;
    }

    public static InteractionResult touched(Player player, Entity entity, InteractionHand hand, Vec3 where) {
        return Events.touched(player, entity, hand) ? InteractionResult.FAIL : null;
    }

    public static BlockState blockBreak(Block block, Level level, BlockPos pos, BlockState state, Player player) {
        return Events.mined(block, level, pos, player) ? null : block.playerWillDestroy(level, pos, state, player);
    }

    public static void serverStart(String[] args) {
        if (Mods.dir == null) Mods.load(Path.of("").toAbsolutePath());
    }

    public static void worldCheck(LevelStorageAccess world) {
        if (!Worlds.refuse(world.getLevelPath(LevelResource.ROOT).normalize().resolve("daggry.txt"))) return;
        try {
            world.close();
        } catch (IOException error) {
            Log.bad("couldn't close the world", error);
        }
        System.exit(1);
    }

    public static void stopping(MinecraftServer server) {
        Events.stopping(server);
    }

    public static boolean hold(ServerLoginPacketListenerImpl login, Connection connection, GameProfile profile) {
        return Hello.hold(connection, Bits.refused(connection, profile), login::disconnect);
    }

    public static boolean answered(ServerLoginPacketListenerImpl login, Connection connection, ServerboundCustomQueryAnswerPacket packet) {
        return Wire.ours(packet) && Hello.answered(connection, Wire.bytes(packet));
    }

    public static CustomQueryPayload readAsk(Identifier id, FriendlyByteBuf from) {
        return Wire.readAsk(id, from);
    }

    public static CustomQueryAnswerPayload readAnswer(int id, FriendlyByteBuf from) {
        return Wire.readAnswer(id, from);
    }

    public static boolean pong(ServerCommonPacketListenerImpl listener, ServerboundPongPacket packet) {
        return Track.pong(listener, packet, packet.getId());
    }

    public static void levelTicked(ServerLevel level) {
        Spots.tick(level);
        Track.record(level);
    }

    public static void changed(BlockState old, LevelChunk chunk, BlockPos at, BlockState now, int flags) {
        if (old != now) Spots.changed(chunk, at, old, now, (flags & Block.UPDATE_MOVE_BY_PISTON) != 0);
    }

    public static boolean ladder(BlockState state, Object block) {
        return state.is((Block) block) || state.getBlock() instanceof LadderBlock;
    }

    public static void pushed(Level level, BlockEntity made) {
        Spots.pushed(level, made);
    }

    public static void started(ServerLevel level, LevelChunk chunk) {
        Spots.started(chunk);
    }

    public static void chunkSaved(SerializableChunkData to, ChunkAccess from) {
        byte[] bytes = from instanceof LevelChunk chunk ? Spots.save(chunk) : from instanceof ImposterProtoChunk shown ? Spots.save(shown.getWrapped()) : Spots.early(from);
        if (bytes != null) to.structureData().putByteArray("daggry", bytes);
    }

    public static void chunkLoaded(ProtoChunk made, SerializableChunkData from) {
        from.structureData().getByteArray("daggry").ifPresent(bytes -> Spots.load(made instanceof ImposterProtoChunk shown ? shown.getWrapped() : made, bytes));
    }

    public static boolean unseen(Entity entity, ServerPlayer viewer) {
        return Track.hidden(entity, viewer);
    }

    public static boolean offTheMap(LivingEntity entity, ServerPlayer viewer) {
        return Track.hidden(entity, viewer);
    }

    public static boolean quiet(PlayerList list, Player from, double x, double y, double z, double range, ResourceKey<Level> world, Packet<?> packet) {
        return Track.quiet(list, from, x, y, z, range, world, packet);
    }

    public static AABB reach(Entity target, ServerGamePacketListenerImpl from) {
        return Track.reach(target, from);
    }

    public static void packetIn(Packet<?> packet, PacketListener listener) {
        Packets.arriving(packet, listener);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void packetNow(Packet packet, PacketListener listener) {
        if (!Packets.handling(packet, listener)) packet.handle(listener);
    }

    public static boolean packetOut(ServerCommonPacketListenerImpl listener, Packet<?> packet, ChannelFutureListener then) {
        return Packets.sending(listener, packet);
    }

    public static boolean arrived(ServerGamePacketListenerImpl listener, ServerboundCustomPayloadPacket packet) {
        String path = Wire.path(packet);
        if (path != null) Inbox.arrived(listener, packet, path);
        return path != null;
    }

    public static void growing(ChunkGenerator generator, WorldGenLevel level, ChunkAccess chunk, int step) {
        Growing.step(generator, level, chunk, step);
    }

    public static boolean pressed(ServerCommonPacketListenerImpl listener, ServerboundCustomClickActionPacket packet) {
        return Showing.answered(listener, packet);
    }
}
