package daggry.loader;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

final class Settings {
    static volatile boolean liveReload;
    static volatile boolean lagCompensation = true;
    static volatile String modsMessage = "";

    static void load() {
        Path file = Mods.dir.resolveSibling("daggry.properties");
        try {
            if (!Files.exists(file)) Files.write(file, List.of("live-reload=off", "lag-compensation=on", "mods-message="));
            Properties all = new Properties();
            try (Reader in = Files.newBufferedReader(file)) {
                all.load(in);
            }
            liveReload = on(all, "live-reload", false);
            lagCompensation = on(all, "lag-compensation", true);
            modsMessage = all.getProperty("mods-message", "").strip();
        } catch (IOException | IllegalArgumentException error) {
            Log.bad("couldn't read " + file + ", using the normal settings", error);
        }
    }

    private static boolean on(Properties all, String name, boolean otherwise) {
        String value = all.getProperty(name, "").strip().toLowerCase(java.util.Locale.ROOT);
        if (value.equals("on") || value.equals("true")) return true;
        if (value.equals("off") || value.equals("false")) return false;
        if (!value.isEmpty()) Log.bad("daggry.properties: " + name + " has to be on or off, not " + value, null);
        return otherwise;
    }
}
