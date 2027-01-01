package daggry.loader;

import java.lang.instrument.Instrumentation;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Path;
import java.util.Arrays;

public final class Agent {
    static Instrumentation jvm;

    public static void premain(String args, Instrumentation jvm) {
        if (!attach(jvm)) return;
        if (ClassLoader.getSystemResource("net/minecraft/bundler/Main.class") != null) {
            Start.checkVersion();
            return;
        }
        long start = System.nanoTime();
        Mods.load(Path.of("").toAbsolutePath());
        Log.say(Mods.all.size() + " mods, ready in " + (System.nanoTime() - start) / 1_000_000 + " ms");
    }

    public static void agentmain(String args, Instrumentation jvm) {
        attach(jvm);
    }

    private static boolean attach(Instrumentation found) {
        if (jvm != null) return false;
        jvm = found;
        jvm.addTransformer(new Patcher());
        return true;
    }

    public static URL[] withUs(URL[] game) {
        URL[] all = Arrays.copyOf(game, game.length + 1);
        all[game.length] = Agent.class.getProtectionDomain().getCodeSource().getLocation();
        return all;
    }

    static Path jar() throws URISyntaxException {
        return Path.of(Agent.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }
}
