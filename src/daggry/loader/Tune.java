package daggry.loader;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;

final class Tune {
    private static final int PAUSE = 20;
    private static final Minecraft game = Minecraft.getInstance();
    private static SoundInstance now;
    private static String id, told;
    private static int wait;

    static void play(String next) {
        if (next != null && next.equals(id)) return;
        if (now != null) game.getSoundManager().stop(now);
        now = null;
        id = next;
        wait = 0;
    }

    static void tick() {
        if (id == null) return;
        var key = Bits.key(id);
        if (key == null || game.getSoundManager().getSoundEvent(key) == null) {
            if (!id.equals(told)) Log.say("the server wants to play " + Letter.clean(id) + ", but you don't have that sound");
            told = id;
            return;
        }
        game.getMusicManager().stopPlaying();
        if (now != null && game.getSoundManager().isActive(now) || wait-- > 0) return;
        wait = PAUSE;
        now = new SimpleSoundInstance(key, SoundSource.MUSIC, 1, 1, SoundInstance.createUnseededRandom(), true, 0, SoundInstance.Attenuation.NONE, 0, 0, 0, true);
        game.getSoundManager().play(now);
    }
}
