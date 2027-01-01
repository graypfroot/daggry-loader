package daggry.loader;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

final class Crash {
    static final String LOADER = "mod ";

    record Cause(LoadedMod mod, String file, int line) {
        String place() {
            return file + (line > 0 ? ", line " + line : "");
        }
    }

    static Cause find(Throwable error) {
        List<Throwable> chain = new ArrayList<>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable at = error; at != null && seen.add(at); at = at.getCause()) chain.add(0, at);
        for (Throwable at : chain) {
            for (StackTraceElement frame : at.getStackTrace()) {
                String loader = frame.getClassLoaderName();
                if (loader == null || !loader.startsWith(LOADER)) continue;
                String file = loader.substring(LOADER.length());
                LoadedMod mod = null;
                for (LoadedMod m : Mods.all) if (mod == null && m.file != null && m.file.getFileName().toString().equals(file)) mod = m;
                return new Cause(mod, file, frame.getLineNumber());
            }
        }
        return null;
    }

    static String describe(Throwable error) {
        Throwable root = error;
        for (int i = 0; i < 50 && root.getCause() != null; i++) root = root.getCause();
        String text = root.getMessage();
        return root.getClass().getSimpleName() + (text == null ? "" : ": " + text.lines().findFirst().orElse(""));
    }
}
