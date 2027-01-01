package daggry.loader;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.common.CommonPacketTypes;
import net.minecraft.network.protocol.cookie.CookiePacketTypes;
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.network.protocol.game.GamePacketTypes;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.network.protocol.ping.PingPacketTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.BlockHitResult;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class PacketNames {
    static final Set<String> ALL = all();

    private static Set<String> all() {
        Set<String> names = new HashSet<>();
        for (Class<?> owner : List.of(GamePacketTypes.class, CommonPacketTypes.class, CookiePacketTypes.class, PingPacketTypes.class)) {
            for (Field field : owner.getDeclaredFields()) {
                if (field.getType() != PacketType.class) continue;
                try {
                    field.setAccessible(true);
                    names.add(((PacketType<?>) field.get(null)).id().getPath());
                } catch (IllegalAccessException error) {
                    throw new IllegalStateException(error);
                }
            }
        }
        names.removeAll(Set.of("bundle", "bundle_delimiter"));
        return names;
    }

    static String of(Packet<?> packet) {
        return packet.type().id().getPath();
    }

    static int sequence(Packet<?> packet) {
        if (packet instanceof ServerboundPlayerActionPacket action) return action.getSequence();
        if (packet instanceof ServerboundUseItemOnPacket use) return use.sequence();
        return packet instanceof ServerboundUseItemPacket use ? use.sequence() : -1;
    }

    static BlockHitResult hit(ServerboundUseItemOnPacket packet) {
        return packet.hitResult();
    }

    static Entity target(Packet<?> packet, ServerLevel level) {
        return packet instanceof ServerboundInteractPacket interact ? level.getEntity(interact.entityId()) : null;
    }

    static void drop(Packet<?> packet) {}

    static Packet<?> vehicle(Entity vehicle) {
        return ClientboundMoveVehiclePacket.fromEntity(vehicle);
    }

    static Packet<?> slot(ServerPlayer player) {
        return new ClientboundSetHeldSlotPacket(player.getInventory().getSelectedSlot());
    }
}
