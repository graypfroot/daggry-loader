package daggry.loader;

import daggry.api.Packet;
import daggry.api.Player;

import net.minecraft.core.BlockPos;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.BlockHitResult;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class Packets {
    private static final Set<String> LATER = Set.of("keep_alive", "configuration_acknowledged", "pong", "ping_request", "cookie_response", "chat", "chat_command", "chat_command_signed", "chat_ack");
    private static final Set<String> SWITCH = Set.of("edit_book", "sign_update", "command_suggestion", "custom_payload");
    private static final Set<String> NEEDED_IN = Set.of("accept_teleportation", "chunk_batch_received", "client_command", "client_information", "chat_session_update", "container_close", "client_tick_end", "player_loaded", "level_loaded");
    private static final Set<String> NEEDED_OUT = Set.of("start_configuration", "keep_alive", "ping", "login", "respawn", "player_position", "block_changed_ack", "chunk_batch_start", "chunk_batch_finished", "player_chat", "move_entity_pos", "move_entity_pos_rot", "disconnect", "level_chunk_with_light");
    private static final Set<String> told = ConcurrentHashMap.newKeySet();
    private static volatile Set<String> wanted = Set.of();
    private static boolean busy;

    private record Seen(String id, Player player, boolean fromPlayer, Object raw, String needs, boolean[] stop) implements Packet {
        @Override
        public void cancel() {
            if (needs == null) stop[0] = true;
            else if (told.add(needs + id)) Log.say(needs + ": minecraft needs " + id.substring(10) + ", it can't be cancelled");
        }
    }

    static void refresh() {
        Set<String> all = new HashSet<>();
        for (LoadedMod mod : Mods.all) {
            for (String name : mod.packets.keySet()) {
                if (PacketNames.ALL.contains(name)) all.add(name);
                else if (told.add(mod.id + "?" + name)) Log.bad(mod.id + ": this minecraft has no packet called " + name, null);
            }
        }
        wanted = Set.copyOf(all);
    }

    private static boolean fire(String name, net.minecraft.network.protocol.Packet<?> raw, ServerPlayer player, boolean from, boolean needed) {
        boolean[] stop = new boolean[1];
        busy = true;
        try {
            for (LoadedMod mod : Mods.all) {
                List<Consumer<Packet>> runs = mod.packets.get(name);
                if (runs == null || mod.off) continue;
                Packet seen = new Seen("minecraft:" + name, new Person(mod, player), from, raw, needed ? mod.id : null, stop);
                for (Consumer<Packet> run : runs) mod.run(from ? "when a player sent " + name : "when " + name + " was sent", () -> run.accept(seen), true);
            }
        } finally {
            busy = false;
        }
        return stop[0];
    }

    @SuppressWarnings("unchecked")
    static void swap(ServerGamePacketListenerImpl listener, net.minecraft.network.protocol.Packet<?> packet) {
        PacketUtils.ensureRunningOnSameThread((net.minecraft.network.protocol.Packet<ServerGamePacketListenerImpl>) packet, listener, (ServerLevel) listener.player.level());
    }

    public static void arriving(net.minecraft.network.protocol.Packet<?> packet, PacketListener listener) {
        if (wanted.isEmpty() || !(listener instanceof ServerGamePacketListenerImpl from)) return;
        String name = PacketNames.of(packet);
        if (name == null || !wanted.contains(name) || Wire.hidden(packet)) return;
        if (SWITCH.contains(name)) {
            swap(from, packet);
        } else if (LATER.contains(name)) {
            MinecraftServer server = Live.current();
            if (server != null) server.execute(() -> {
                if (Events.here(from.player)) fire(name, packet, from.player, true, true);
            });
        }
    }

    public static boolean handling(net.minecraft.network.protocol.Packet<?> packet, PacketListener listener) {
        if (wanted.isEmpty() || !(listener instanceof ServerGamePacketListenerImpl from) || !Events.here(from.player)) return false;
        String name = PacketNames.of(packet);
        if (name == null || !wanted.contains(name) || LATER.contains(name) || Wire.hidden(packet)) return false;
        if (!fire(name, packet, from.player, true, NEEDED_IN.contains(name))) return false;
        undo(from, packet, name);
        return true;
    }

    private static void undo(ServerGamePacketListenerImpl listener, net.minecraft.network.protocol.Packet<?> packet, String name) {
        ServerPlayer player = listener.player;
        PacketNames.drop(packet);
        if (player.hasDisconnected()) return;
        int sequence = PacketNames.sequence(packet);
        if (sequence >= 0) listener.ackBlockChangesUpTo(sequence);
        if (packet instanceof ServerboundPlayerActionPacket action) resend(listener, action.getPos());
        if (packet instanceof ServerboundUseItemOnPacket use) {
            BlockHitResult hit = PacketNames.hit(use);
            resend(listener, hit.getBlockPos());
            resend(listener, hit.getBlockPos().relative(hit.getDirection()));
        }
        if (name.equals("interact")) touched(player, PacketNames.target(packet, (ServerLevel) player.level()));
        if (name.startsWith("move_")) Bits.notFlying(player);
        if (name.startsWith("move_player")) {
            if (!Moves.waiting(player)) listener.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
        } else if (name.equals("move_vehicle")) {
            if (player.getRootVehicle() != player) listener.send(PacketNames.vehicle(player.getRootVehicle()));
        } else if (name.equals("set_carried_item")) {
            listener.send(PacketNames.slot(player));
        } else if (sequence >= 0 || name.equals("interact") || name.startsWith("container_") || name.equals("set_creative_mode_slot")) {
            player.containerMenu.sendAllDataToRemote();
            if (player.containerMenu != player.inventoryMenu) player.inventoryMenu.sendAllDataToRemote();
        }
    }

    private static void touched(ServerPlayer player, Entity entity) {
        if (entity instanceof net.minecraft.world.entity.Mob && !entity.isRemoved() && !entity.hasPassenger(player)) Track.again(entity, player);
    }

    private static void resend(ServerGamePacketListenerImpl listener, BlockPos at) {
        if (listener.player.level().hasChunkAt(at) && listener.player.distanceToSqr(at.getX(), at.getY(), at.getZ()) < 4096) listener.send(new ClientboundBlockUpdatePacket(listener.player.level(), at));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean sending(PacketListener listener, net.minecraft.network.protocol.Packet<?> packet) {
        if (wanted.isEmpty() || busy || !(listener instanceof ServerGamePacketListenerImpl to)) return false;
        MinecraftServer server = Live.current();
        if (server == null || !server.isSameThread() || !Events.here(to.player)) return false;
        if (!(packet instanceof BundlePacket<?> bundle)) return sending(to, packet);
        List<net.minecraft.network.protocol.Packet<?>> kept = new ArrayList<>();
        int all = 0;
        for (net.minecraft.network.protocol.Packet<?> one : bundle.subPackets()) {
            all++;
            if (!sending(to, one)) kept.add(one);
        }
        if (kept.size() == all) return false;
        if (kept.isEmpty()) return true;
        busy = true;
        try {
            to.send(new ClientboundBundlePacket((Iterable) kept));
        } finally {
            busy = false;
        }
        return true;
    }

    private static boolean sending(ServerGamePacketListenerImpl to, net.minecraft.network.protocol.Packet<?> packet) {
        String name = PacketNames.of(packet);
        if (name == null || !wanted.contains(name) || Wire.hidden(packet)) return false;
        return fire(name, packet, to.player, false, NEEDED_OUT.contains(name));
    }
}
