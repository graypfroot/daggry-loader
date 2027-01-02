package daggry.loader;

import net.minecraft.ChatFormatting;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.concurrent.Executor;

final class ServerSide extends Side {
    private final MinecraftServer server;

    private ServerSide(MinecraftServer server) {
        this.server = server;
    }

    static void start(MinecraftServer server) {
        Settings.load();
        Side.now = new ServerSide(server);
        Language.inject(new Names(Language.getInstance()));
        Log.say(Mods.all.size() + " mods");
        if (!Errors.none()) Log.bad(Errors.title() + "\n" + Errors.text(), null);
        for (LoadedMod mod : Mods.all) Noises.blocks(mod);
        for (LoadedMod mod : Mods.all) for (Runnable run : mod.start) mod.run("while the server was starting", run);
        Reload.watch();
    }

    @Override
    Executor main() {
        return server;
    }

    @Override
    void show(String text, boolean bad) {
        server.execute(() -> {
            var line = Component.literal(text.replace("\r", ""));
            if (bad) line.withStyle(ChatFormatting.RED);
            for (ServerPlayer player : server.getPlayerList().getPlayers()) if (Bits.op(player)) player.sendSystemMessage(line);
        });
    }

    @Override
    boolean keepsGoing() {
        return true;
    }

    @Override
    Reload.When when() {
        return Settings.liveReload ? Reload.When.NOW : Reload.When.ASK;
    }
}
