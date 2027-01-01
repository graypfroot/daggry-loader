package daggry.loader;

import io.netty.buffer.Unpooled;

import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.network.protocol.login.ClientboundCustomQueryPacket;
import net.minecraft.network.protocol.login.ServerboundCustomQueryAnswerPacket;
import net.minecraft.network.protocol.login.custom.CustomQueryAnswerPayload;
import net.minecraft.network.protocol.login.custom.CustomQueryPayload;
import net.minecraft.resources.Identifier;

public final class Wire {
    private static final Identifier HELLO = Identifier.fromNamespaceAndPath("daggry", "mods");

    private record Ask(byte[] bytes) implements CustomQueryPayload {
        @Override
        public Identifier id() {
            return HELLO;
        }

        @Override
        public void write(FriendlyByteBuf to) {
            to.writeBytes(bytes);
        }
    }

    private record Answer(byte[] bytes) implements CustomQueryAnswerPayload {
        @Override
        public void write(FriendlyByteBuf to) {
            if (bytes != null) to.writeBytes(bytes);
        }
    }

    static void ask(Connection connection, byte[] bytes) {
        connection.send(new ClientboundCustomQueryPacket(Hello.ID, new Ask(bytes)));
    }

    static void answer(Connection connection, ClientboundCustomQueryPacket to, byte[] bytes) {
        connection.send(new ServerboundCustomQueryAnswerPacket(to.transactionId(), new Answer(bytes)));
    }

    private static byte[] rest(FriendlyByteBuf from) {
        int length = from.readableBytes();
        if (length > Hello.BIGGEST) throw new IllegalArgumentException("that's too much, " + length + " bytes");
        byte[] bytes = new byte[length];
        from.readBytes(bytes);
        return bytes;
    }

    public static CustomQueryPayload readAsk(Identifier id, FriendlyByteBuf from) {
        return id.equals(HELLO) ? new Ask(rest(from)) : null;
    }

    public static CustomQueryAnswerPayload readAnswer(int id, FriendlyByteBuf from) {
        return id == Hello.ID ? new Answer(from.readBoolean() ? rest(from) : null) : null;
    }

    static byte[] bytes(ClientboundCustomQueryPacket packet) {
        if (!packet.payload().id().equals(HELLO)) return null;
        FriendlyByteBuf to = new FriendlyByteBuf(Unpooled.buffer());
        packet.payload().write(to);
        return rest(to);
    }

    static boolean ours(ServerboundCustomQueryAnswerPacket packet) {
        return packet.transactionId() == Hello.ID;
    }

    static byte[] bytes(ServerboundCustomQueryAnswerPacket packet) {
        if (packet.payload() == null || packet.payload() instanceof Answer answer && answer.bytes == null) return null;
        FriendlyByteBuf to = new FriendlyByteBuf(Unpooled.buffer());
        packet.payload().write(to);
        return rest(to);
    }

    private static CustomPacketPayload payload(String path) {
        return new DiscardedPayload(Identifier.fromNamespaceAndPath("daggry", path));
    }

    private static String path(CustomPacketPayload payload) {
        return payload instanceof DiscardedPayload one && one.id().getNamespace().equals("daggry") ? one.id().getPath() : null;
    }

    static ServerboundCustomPayloadPacket up(String path) {
        return new ServerboundCustomPayloadPacket(payload(path));
    }

    static ClientboundCustomPayloadPacket down(String path) {
        return new ClientboundCustomPayloadPacket(payload(path));
    }

    static String path(ServerboundCustomPayloadPacket packet) {
        return path(packet.payload());
    }

    static String path(ClientboundCustomPayloadPacket packet) {
        return path(packet.payload());
    }

    static Packet<?> ping(int id) {
        return new ClientboundPingPacket(id);
    }

    static boolean hidden(Packet<?> packet) {
        if (packet instanceof ClientboundPingPacket ping) return Track.ours(ping.getId());
        if (packet instanceof ServerboundPongPacket pong) return Track.ours(pong.getId());
        return packet instanceof ServerboundCustomPayloadPacket up && path(up) != null || packet instanceof ClientboundCustomPayloadPacket down && path(down) != null;
    }
}
