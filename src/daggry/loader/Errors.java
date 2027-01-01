package daggry.loader;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;

final class Errors {
    private static final Map<String, String> all = new ConcurrentSkipListMap<>();
    static volatile boolean shown;

    static void set(Path file, String text) {
        all.put(file.getFileName().toString(), clean(text));
        refresh();
    }

    static void add(LoadedMod mod, String text) {
        if (mod.file == null) return;
        all.merge(mod.file.getFileName().toString(), clean(text), (before, now) -> before + "\n\n" + now);
        refresh();
    }

    static void clear(Path file) {
        if (all.remove(file.getFileName().toString()) != null) refresh();
    }

    static boolean none() {
        return all.isEmpty();
    }

    static String text() {
        return String.join("\n\n", all.values());
    }

    static String title() {
        int count = all.size();
        return count == 1 ? "1 mod has an error" : count + " mods have errors";
    }

    private static String clean(String text) {
        return text.replace("\r", "").replace("\t", "    ");
    }

    private static void refresh() {
        if (!shown) return;
        Minecraft game = Minecraft.getInstance();
        game.execute(() -> {
            Screen screen = game.gui.screen();
            if (screen instanceof ErrorScreen) game.gui.setScreen(none() ? new TitleScreen() : new ErrorScreen());
            else if (screen instanceof TitleScreen) screen.resize(screen.width, screen.height);
        });
    }

    static void addButton(TitleScreen screen) {
        if (none()) return;
        Component label = Component.literal(title());
        Minecraft game = Minecraft.getInstance();
        Button button = Button.builder(label, b -> game.gui.setScreen(new ErrorScreen())).bounds(4, 4, screen.getFont().width(label) + 16, 20).build();
        try {
            Method add = Screen.class.getDeclaredMethod("addRenderableWidget", GuiEventListener.class);
            add.setAccessible(true);
            add.invoke(screen, button);
        } catch (ReflectiveOperationException error) {
            Log.bad("couldn't show the mod errors on the title screen", error);
        }
    }
}
