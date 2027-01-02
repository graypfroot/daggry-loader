package daggry.loader;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.Holder;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.protocol.common.ClientboundClearDialogPacket;
import net.minecraft.network.protocol.common.ClientboundShowDialogPacket;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dialog.Dialog;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

final class Showing {
    static final double BLUR = 1e-7;

    static boolean window(ServerPlayer player, int number, JsonObject json) {
        if (json.getAsJsonArray("actions").isEmpty()) {
            json.addProperty("type", "notice");
            json.add("action", json.remove("exit_action"));
        }
        Dialog dialog = Dialog.DIRECT_CODEC.parse(player.registryAccess().createSerializationContext(JsonOps.INSTANCE), json).getOrThrow(IllegalArgumentException::new);
        player.connection.send(new ClientboundShowDialogPacket(Holder.direct(dialog)));
        return true;
    }

    static void hide(ServerPlayer player) {
        player.connection.send(ClientboundClearDialogPacket.INSTANCE);
    }

    static boolean answered(ServerCommonPacketListenerImpl listener, ServerboundCustomClickActionPacket packet) {
        String[] part = packet.id().getPath().split("/");
        if (!packet.id().getNamespace().equals("daggry") || part.length != 3 || !part[0].equals("window")) return false;
        MinecraftServer server = Live.current();
        if (server == null || !(listener instanceof ServerGamePacketListenerImpl game)) return true;
        if (!server.isSameThread()) return false;
        Windows.answered(game.player, part[1], part[2], () -> {
            JsonElement values = packet.payload().map(tag -> NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, tag)).orElse(null);
            return values instanceof JsonObject all ? all : new JsonObject();
        });
        return true;
    }
}
