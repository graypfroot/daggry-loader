package daggry.loader;

import daggry.api.ClientMessage;
import daggry.api.Place;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.resources.sounds.EntityBoundSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.sounds.SoundSource;

import java.util.HashSet;
import java.util.Set;

final class ClientMods implements ModClient.Screen {
    static final ClientMods SCREEN = new ClientMods();
    private static final Minecraft game = Minecraft.getInstance();
    private static ClientPacketListener last;
    private static int ping = -1;
    private static final Set<String> told = new HashSet<>();

    static ClientMods screen() {
        return game.player == null || game.getConnection() == null ? null : SCREEN;
    }

    static Match.Deal deal() {
        ClientPacketListener listener = game.getConnection();
        Match.Deal deal = Match.deal;
        return listener != null && deal != null && deal.connection() == listener.getConnection() ? deal : null;
    }

    static boolean home() {
        ClientPacketListener listener = game.getConnection();
        return listener != null && listener.getConnection().isMemoryConnection();
    }

    static boolean press(String mod, String key) {
        Match.Deal deal = deal();
        if (!home() && (deal == null || !deal.keys().contains(mod + "/" + key))) return false;
        SCREEN.send("key/" + mod + "/" + key + "/" + SCREEN.look());
        return true;
    }

    private static ClientPacketListener fresh() {
        ClientPacketListener now = game.player == null ? null : game.getConnection();
        if (now != last) {
            last = now;
            ping = -1;
            Tune.play(null);
            Keys.told.clear();
            told.clear();
            Overlay.clear();
            for (LoadedMod mod : Mods.all) {
                if (mod.half == null) continue;
                mod.half.clocks.removeIf(clock -> clock.untilClosed);
                if (now != null && !home() && !mod.half.stopped) mod.half.off = false;
            }
        }
        return now;
    }

    static void tick() {
        if (fresh() == null) return;
        Tune.tick();
        String warning = Match.warning;
        if (warning != null) {
            Match.warning = null;
            Side.now.show(warning, false);
        }
        if (game.isPaused()) return;
        for (LoadedMod mod : Mods.all) {
            LoadedMod half = mod.half;
            if (half == null || half.off) continue;
            for (Runnable run : half.screen.ticks) half.run("in client.onTick", run);
            Live.clocks(half);
        }
    }

    static void arrived(String path) {
        fresh();
        if (path.startsWith("draw/")) Overlay.arrived(path);
        String[] part = path.split("/", 4);
        if (part.length == 2 && part[0].equals("ping") && part[1].matches("[0-9]{1,6}")) ping = Integer.parseInt(part[1]);
        if (part[0].equals("music")) Tune.play(part.length == 1 ? null : path.substring(6).replaceFirst("/", ":"));
        if (part.length != 4 || !part[0].equals("msg") || game.player == null) return;
        LoadedMod mod = Mods.byId(part[1]), half = mod == null ? null : mod.half;
        Letter<ClientMessage> letter = half == null ? null : Letter.find(half.screen.letters, part[2]);
        if (letter == null) {
            if (mod != null && (half == null || !half.off) && told.size() < 100 && told.add(part[1] + "/" + part[2])) Log.say(part[1] + ": the server sent " + Letter.clean(part[2]) + ", but there's no client.onReceive for it in your file. maybe it has another version");
            return;
        }
        Given given;
        try {
            given = new Given(letter, letter.open(part[3]));
        } catch (Letter.Unfit error) {
            if (told.size() < 100 && told.add(part[1] + "/" + part[2] + "!")) Log.bad(half.id + ": " + part[2] + " from the server doesn't fit, " + error.getMessage(), null);
            return;
        }
        half.run("when " + part[2] + " arrived", () -> letter.run.accept(given), true);
    }

    @Override
    public boolean has(String mod) {
        Match.Deal deal = deal();
        return home() || deal != null && deal.mods().contains(mod);
    }

    @Override
    public void send(String path) {
        game.getConnection().send(Wire.up(path));
    }

    @Override
    public String look() {
        return Inbox.look(game.player.getYRot(), game.player.getXRot());
    }

    @Override
    public String name() {
        return game.player.getName().getString();
    }

    @Override
    public Place place() {
        var player = game.player;
        return new Place(Bits.name(player.level()), player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
    }

    @Override
    public int ping() {
        if (home()) return 0;
        if (ping >= 0) return ping;
        var info = game.getConnection().getPlayerInfo(game.player.getUUID());
        return info == null ? 0 : info.getLatency();
    }

    @Override
    public void tell(String text) {
        game.player.sendSystemMessage(Component.literal(text));
    }

    @Override
    public void hint(String text) {
        new ClientboundSetActionBarTextPacket(Component.literal(text)).handle(game.getConnection());
    }

    @Override
    public void title(String big, String small) {
        new ClientboundSetSubtitleTextPacket(Component.literal(small)).handle(game.getConnection());
        new ClientboundSetTitleTextPacket(Component.literal(big)).handle(game.getConnection());
    }

    @Override
    public void sound(LoadedMod mod, String sound, float volume, float pitch) {
        var event = Noises.of(mod, sound).value();
        if (Noises.follows(mod, sound)) game.getSoundManager().play(new EntityBoundSoundInstance(event, SoundSource.PLAYERS, volume, pitch, game.player, game.player.getRandom().nextLong()));
        else game.player.playSound(event, volume, pitch);
    }

    @Override
    public void draw(LoadedMod mod, String place, Drawing what) {
        Overlay.put(mod.id, place, what, mod);
    }
}
