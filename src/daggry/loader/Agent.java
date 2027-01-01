package daggry.loader;

import java.lang.instrument.Instrumentation;
import java.nio.file.Path;

public final class Agent {
    public static void premain(String args, Instrumentation jvm) {
        long start = System.nanoTime();
        jvm.addTransformer(new Patcher());
        Mods.load(Path.of("").toAbsolutePath());
        Log.say(Mods.all.size() + " mods, ready in " + (System.nanoTime() - start) / 1_000_000 + " ms");
    }
}
