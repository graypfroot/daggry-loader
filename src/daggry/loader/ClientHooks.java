package daggry.loader;

import net.minecraft.CrashReport;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.login.ClientboundCustomQueryPacket;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;

public final class ClientHooks {
    public static void titleScreen(TitleScreen screen) {
        ClientSide.addButton(screen);
    }

    public static void started() {
        Side.now = new ClientSide();
        for (LoadedMod mod : Mods.all)
            for (Runnable run : mod.start) mod.run("while the game was starting", run);
        Reload.watch();
    }

    public static boolean openWorld(WorldOpenFlows opener, LevelStorageAccess world, Runnable back) {
        return WorldCheck.hold(opener, world, back);
    }

    public static KeyMapping[] addKeys(KeyMapping[] keys) {
        return Keys.add(keys);
    }

    public static void checkKeys() {
        Keys.check();
    }

    public static boolean crashed(Minecraft game, CrashReport report) {
        return Rescue.recover(game, report);
    }

    public static void draw(Hud hud, GuiGraphicsExtractor to) {
        Overlay.draw(new Pen(to));
    }

    public static void tick() {
        ClientMods.tick();
    }

    public static boolean arrived(ClientCommonPacketListenerImpl listener, ClientboundCustomPayloadPacket packet) {
        String path = Wire.path(packet);
        if (path == null) return false;
        Minecraft game = Minecraft.getInstance();
        if (!(listener instanceof ClientPacketListener play)) return true;
        if (game.isSameThread()) ClientMods.arrived(path);
        else PacketUtils.ensureRunningOnSameThread(packet, play, game.packetProcessor());
        return true;
    }

    public static boolean asked(ClientHandshakePacketListenerImpl listener, Connection connection, ClientboundCustomQueryPacket packet) {
        byte[] question = Wire.bytes(packet);
        if (question == null) return false;
        Minecraft.getInstance().execute(() -> {
            if (!connection.isConnected()) return;
            String problem;
            try {
                problem = Match.apply(connection, question);
            } catch (Throwable error) {
                Log.bad("couldn't match the mods with this server", error);
                problem = "something went wrong while matching your mods with this server.";
            }
            if (problem == null) Wire.answer(connection, packet, Match.answer());
            else connection.disconnect(Component.literal(problem));
        });
        return true;
    }
}
