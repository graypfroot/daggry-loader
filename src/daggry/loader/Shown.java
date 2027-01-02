package daggry.loader;

import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

final class Shown {
    private record Bar(LoadedMod mod, String text, float part, BossEvent.BossBarColor color) {}

    private record Drawn(LoadedMod mod, Drawing what) {}

    private static final class Strip extends BossEvent {
        Strip(Bar bar) {
            super(UUID.randomUUID(), Component.literal(bar.text), bar.color, BossBarOverlay.PROGRESS);
            setProgress(bar.part);
        }
    }

    private static final class View {
        final Map<String, Bar> bars = new LinkedHashMap<>();
        final Map<String, Strip> strips = new HashMap<>();
        final Map<String, Drawn> drawn = new LinkedHashMap<>();
        final Map<String, Drawing> sent = new HashMap<>();
    }

    private static final Map<UUID, View> views = new HashMap<>();

    private static View view(ServerPlayer player) {
        return views.computeIfAbsent(player.getUUID(), id -> new View());
    }

    static void bar(LoadedMod mod, ServerPlayer player, String text, double part, String color) {
        view(player).bars.put(mod.id, new Bar(mod, text, (float) part, BossEvent.BossBarColor.valueOf(color.toUpperCase(Locale.ROOT))));
    }

    static void hideBar(LoadedMod mod, ServerPlayer player) {
        view(player).bars.remove(mod.id);
    }

    static void draw(LoadedMod mod, ServerPlayer player, String place, Drawing what) {
        if (!Hello.sees(player.getUUID())) return;
        String path = mod.id + "/" + place;
        if (what.empty()) view(player).drawn.remove(path);
        else view(player).drawn.put(path, new Drawn(mod, what));
    }

    static void left(ServerPlayer player) {
        views.remove(player.getUUID());
        Windows.left(player);
    }

    static void tick() {
        Windows.tick();
        List<Runnable> send = new ArrayList<>();
        views.entrySet().removeIf(one -> {
            ServerPlayer player = Live.server().getPlayerList().getPlayer(one.getKey());
            return player == null || tick(packet -> send.add(() -> player.connection.send(packet)), one.getValue());
        });
        send.forEach(Runnable::run);
    }

    private static boolean tick(Consumer<Packet<?>> to, View view) {
        view.bars.values().removeIf(bar -> bar.mod.off);
        view.drawn.values().removeIf(one -> one.mod.off);
        view.strips.entrySet().removeIf(one -> {
            if (view.bars.containsKey(one.getKey())) return false;
            to.accept(ClientboundBossEventPacket.createRemovePacket(one.getValue().getId()));
            return true;
        });
        view.bars.forEach((id, bar) -> update(to, view.strips, id, bar));
        view.sent.keySet().removeIf(path -> {
            if (view.drawn.containsKey(path)) return false;
            send(to, path, "");
            return true;
        });
        view.drawn.forEach((path, one) -> {
            Drawing what = one.what;
            if (what.equals(view.sent.put(path, what))) return;
            send(to, path, what.color().isEmpty() ? HexFormat.of().formatHex(what.text().getBytes(StandardCharsets.UTF_8)) : what.part() + "/" + what.color());
        });
        return view.strips.isEmpty() && view.sent.isEmpty();
    }

    private static void send(Consumer<Packet<?>> to, String path, String what) {
        to.accept(Wire.down("draw/" + path + "/" + what));
    }

    private static void update(Consumer<Packet<?>> to, Map<String, Strip> strips, String id, Bar bar) {
        Strip strip = strips.get(id);
        if (strip == null) {
            strips.put(id, strip = new Strip(bar));
            to.accept(ClientboundBossEventPacket.createAddPacket(strip));
            return;
        }
        if (!strip.getName().getString().equals(bar.text)) {
            strip.setName(Component.literal(bar.text));
            to.accept(ClientboundBossEventPacket.createUpdateNamePacket(strip));
        }
        if (strip.getProgress() != bar.part) {
            strip.setProgress(bar.part);
            to.accept(ClientboundBossEventPacket.createUpdateProgressPacket(strip));
        }
        if (strip.getColor() != bar.color) {
            strip.setColor(bar.color);
            to.accept(ClientboundBossEventPacket.createUpdateStylePacket(strip));
        }
    }
}
