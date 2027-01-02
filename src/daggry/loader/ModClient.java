package daggry.loader;

import daggry.api.Client;
import daggry.api.ClientMessage;
import daggry.api.Place;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

final class ModClient implements Client {
    interface Screen {
        boolean has(String mod);

        void send(String path);

        String look();

        String name();

        Place place();

        int ping();

        void tell(String text);

        void hint(String text);

        void title(String big, String small);

        void sound(LoadedMod mod, String sound, float volume, float pitch);

        void draw(LoadedMod mod, String place, Drawing what);
    }

    final LoadedMod mod;
    final List<Letter<ClientMessage>> letters = new CopyOnWriteArrayList<>();
    final List<Runnable> ticks = new CopyOnWriteArrayList<>();
    boolean used;

    ModClient(LoadedMod mod) {
        this.mod = mod;
    }

    @Override
    public void onReceive(String message, Consumer<ClientMessage> run) {
        mod.onlyWhileLoading("use client.onReceive");
        Letter.add(letters, new Letter<>(message, run));
    }

    @Override
    public void onTick(Runnable run) {
        mod.onlyWhileLoading("use client.onTick");
        ticks.add(run);
    }

    private Screen screen(String what, String instead) {
        if (!mod.client) throw new IllegalStateException("client." + what + " only works in client code" + instead);
        Screen screen = Side.now.screen();
        if (screen == null) throw new IllegalStateException("client." + what + " only works while you're in a world");
        return screen;
    }

    @Override
    public void send(String message, Object... values) {
        Screen screen = screen("send", ", this is already the server. to reach the player's game use player.send");
        String packed = mod.pack(mod.letters, message, values, "game.onReceive");
        if (packed != null && screen.has(mod.id)) screen.send("msg/" + mod.id + "/" + message + "/" + screen.look() + "/" + packed);
    }

    @Override
    public boolean canSend() {
        return screen("canSend", ", use player.canSend here").has(mod.id);
    }

    @Override
    public String name() {
        return screen("name", ", use player.name here").name();
    }

    @Override
    public Place place() {
        return screen("place", ", use player.place here").place();
    }

    @Override
    public int ping() {
        return screen("ping", ", use player.ping here").ping();
    }

    @Override
    public void tell(String text) {
        screen("tell", ", use player.tell here").tell(text);
    }

    @Override
    public void hint(String text) {
        screen("hint", ", use player.hint here").hint(text);
    }

    @Override
    public void title(String big, String small) {
        screen("title", ", use player.title here").title(big, small);
    }

    @Override
    public daggry.api.Setting setting(String name, boolean normal) {
        return mod.setting(name, ModSetting.Kind.YES, normal, true);
    }

    @Override
    public daggry.api.Setting setting(String name, int normal) {
        return mod.setting(name, ModSetting.Kind.NUMBER, normal, true);
    }

    @Override
    public daggry.api.Setting setting(String name, double normal) {
        return mod.setting(name, ModSetting.Kind.DECIMAL, normal, true);
    }

    @Override
    public daggry.api.Setting setting(String name, String normal) {
        return mod.setting(name, ModSetting.Kind.TEXT, normal, true);
    }

    @Override
    public void draw(String where, String text) {
        draw(where, Drawing.text(text));
    }

    @Override
    public void draw(String where, double part, String color) {
        draw(where, Drawing.bar(part, color));
    }

    private void draw(String where, Drawing what) {
        screen("draw", ", use player.draw here").draw(mod, Drawing.place(where), what);
    }

    @Override
    public void sound(String sound, double volume, double pitch) {
        screen("sound", ", use player.sound here").sound(mod, sound, Noises.volume(volume), Noises.pitch(pitch));
    }
}
