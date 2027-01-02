package daggry.loader;

import daggry.api.Message;
import daggry.api.Place;

import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Mth;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

final class Inbox {
    private static final int MOST_WAITING = 100;
    private static final Map<UUID, AtomicInteger> waiting = new ConcurrentHashMap<>();
    private static final Set<UUID> flooding = ConcurrentHashMap.newKeySet();
    private static final int MOST_PRESSES = 5;
    private static final Map<String, Integer> pressed = new HashMap<>();
    private static final Set<String> told = ConcurrentHashMap.newKeySet();
    private static int tick;

    static String look(float yaw, float pitch) {
        return String.format("%08x%08x", Float.floatToRawIntBits(yaw), Float.floatToRawIntBits(pitch));
    }

    private static void turn(ServerPlayer player, String look) {
        if (!look.matches("[0-9a-f]{16}")) return;
        float yaw = Float.intBitsToFloat(Integer.parseUnsignedInt(look.substring(0, 8), 16)), pitch = Float.intBitsToFloat(Integer.parseUnsignedInt(look.substring(8), 16));
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) return;
        player.setYRot(Mth.wrapDegrees(yaw));
        player.setXRot(Math.max(-90, Math.min(90, pitch)));
        player.setYHeadRot(player.getYRot());
    }

    static void arrived(ServerGamePacketListenerImpl listener, Packet<?> packet, String path) {
        MinecraftServer server = Live.current();
        if (server == null) return;
        if (server.isSameThread()) handle(listener.player, path);
        else if (queue(listener.player)) Packets.swap(listener, packet);
    }

    private static boolean queue(ServerPlayer from) {
        AtomicInteger open = waiting.computeIfAbsent(from.getUUID(), id -> new AtomicInteger());
        if (open.incrementAndGet() <= MOST_WAITING) return true;
        open.decrementAndGet();
        if (flooding.add(from.getUUID())) Log.say(from.getName().getString() + " sends too much at once, dropping some of it");
        return false;
    }

    private static void handle(ServerPlayer player, String path) {
        AtomicInteger open = waiting.get(player.getUUID());
        if (open != null) open.decrementAndGet();
        MinecraftServer server = Live.current();
        if (server == null || player.hasDisconnected() || !Hello.friend(player.getUUID())) return;
        if (server.getTickCount() != tick) {
            tick = server.getTickCount();
            pressed.clear();
        }
        String[] part = path.split("/", 5);
        if (part.length == 4 && part[0].equals("key") && pressed.merge(player.getUUID() + part[1] + "/" + part[2], 1, Integer::sum) <= MOST_PRESSES) {
            turn(player, part[3]);
            Presses.run(player, part[1], part[2]);
        } else if (part.length == 4 && part[0].equals("window")) {
            Windows.answered(player, part[1], part[2], () -> Windows.unpack(part[3]));
        } else if (part.length == 5 && part[0].equals("msg")) {
            turn(player, part[3]);
            read(player, part[1], part[2], part[4]);
        }
    }

    private static void read(ServerPlayer player, String id, String name, String packed) {
        LoadedMod mod = Mods.byId(id);
        Letter<Message> letter = mod == null || mod.off ? null : Letter.find(mod.letters, name);
        if (letter == null) {
            if (mod != null && !mod.off && told.size() < 1000 && told.add(player.getUUID() + id + "?")) Log.say(id + ": " + player.getName().getString() + " sent " + Letter.clean(name) + ", but there's no game.onReceive for it here. maybe they have another version");
            return;
        }
        Map<String, Object> values;
        try {
            values = open(mod, letter, packed);
        } catch (Letter.Unfit error) {
            if (told.size() < 1000 && told.add(player.getUUID() + id + "/" + name)) Log.say(id + ": " + name + " from " + player.getName().getString() + " doesn't fit, " + error.getMessage());
            return;
        }
        mod.run("when " + name + " arrived", () -> letter.run.accept(new Given.FromPlayer(letter, values, new Person(mod, player))), true);
    }

    private static Map<String, Object> open(LoadedMod mod, Letter<Message> letter, String packed) {
        Map<String, Object> values = new HashMap<>(letter.open(packed));
        for (ModCommand.Part part : letter.parts) {
            Object value = values.get(part.name());
            if (part.kind() == ModCommand.Kind.PLAYER && value != null) {
                ServerPlayer other = Live.server().getPlayerList().getPlayerByName((String) value);
                if (other == null) throw new Letter.Unfit(value + " isn't here");
                values.put(part.name(), new Person(mod, other));
            } else if (value instanceof Place place) {
                try {
                    Live.level(place.world());
                    Live.spot(place);
                } catch (IllegalArgumentException error) {
                    throw new Letter.Unfit(error.getMessage());
                }
            }
        }
        return values;
    }

    static void left(ServerPlayer player) {
        UUID id = player.getUUID();
        waiting.remove(id);
        flooding.remove(id);
        told.removeIf(text -> text.startsWith(id.toString()));
    }
}
