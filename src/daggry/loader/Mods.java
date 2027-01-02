package daggry.loader;

import daggry.api.Game;
import daggry.api.Mod;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.JarURLConnection;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

final class Mods {
    static final List<LoadedMod> all = new CopyOnWriteArrayList<>();
    static final Map<String, String> failed = new ConcurrentHashMap<>();
    static Path dir;
    static Map<Path, String> seen = Map.of();
    private static Path cache;
    private static final ThreadLocal<StandardJavaFileManager> MANAGER = ThreadLocal.withInitial(() -> ToolProvider.getSystemJavaCompiler().getStandardFileManager(null, null, null));
    private static final Set<Path> used = ConcurrentHashMap.newKeySet();
    private static final Pattern ID = Pattern.compile("@Mod\\s*\\(\\s*\"([^\"]+)\"");

    static void load(Path game) {
        Groups.ready();
        dir = game.resolve("mods");
        cache = game.resolve(".daggry").resolve("compiled");
        if (!Files.isDirectory(dir)) return;
        List<Path> files;
        try (Stream<Path> found = Files.list(dir)) {
            seen = Reload.look();
            files = found.filter(f -> f.toString().endsWith(".java")).sorted().toList();
        } catch (IOException error) {
            Log.bad("couldn't read " + dir, error);
            return;
        }
        Map<Path, Throwable> broken = new ConcurrentHashMap<>();
        Map<Path, Path> compiled = new ConcurrentHashMap<>();
        files.parallelStream().forEach(file -> {
            try {
                compiled.put(file, compile(file));
            } catch (Throwable error) {
                broken.put(file, error);
            }
        });
        if (!files.isEmpty() && ToolProvider.getSystemJavaCompiler() == null && server()) {
            Log.bad("this java can't compile mods, a server needs a jdk and not a jre.\nnothing was started, so your world is safe.", null);
            System.exit(1);
        }
        for (Path file : files) {
            try {
                if (broken.containsKey(file)) throw broken.get(file);
                for (LoadedMod mod : read(file, compiled.get(file))) {
                    all.add(mod);
                    Choices.finish(mod);
                    Log.say("loaded " + mod.id);
                }
            } catch (Throwable error) {
                Log.bad(problem(file, error), null);
                Errors.set(file, problem(file, error));
                String[] lines = String.valueOf(error.getMessage()).split("\n");
                failed(file, error.getMessage() == null ? "didn't load" : lines.length > 1 ? lines[0] + ", " + lines[1].strip() : lines[0]);
            }
        }
    }

    static void tidy() {
        long old = System.currentTimeMillis() - Duration.ofDays(1).toMillis();
        try (Stream<Path> kept = Files.list(cache)) {
            for (Path dir : kept.toList()) {
                if (used.contains(dir) || !dir.getFileName().toString().matches("[0-9a-f]{24}") || Files.getLastModifiedTime(dir).toMillis() > old) continue;
                try (Stream<Path> inside = Files.walk(dir)) {
                    for (Path file : inside.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
                }
            }
        } catch (IOException error) {
            Log.say("couldn't tidy " + cache + ", " + error);
        }
    }

    static boolean server() {
        return Mods.class.getClassLoader().getResource("net/minecraft/client/main/Main.class") == null;
    }

    static LoadedMod byId(String id) {
        for (LoadedMod mod : all) if (mod.id.equals(id)) return mod;
        return null;
    }

    static String problem(Path file, Throwable error) {
        if (error instanceof Broken) return file.getFileName() + ": " + error.getMessage();
        StringBuilder text = new StringBuilder(file.getFileName() + " didn't load, " + (error.getMessage() == null ? error.toString() : error.getMessage()));
        for (StackTraceElement at : error.getStackTrace()) {
            if (!file.getFileName().toString().equals(at.getFileName())) continue;
            text.append("\n  line ").append(at.getLineNumber());
            break;
        }
        return text.toString();
    }

    private static void failed(Path file, String why) {
        try {
            Matcher ids = ID.matcher(Files.readString(file));
            while (ids.find()) failed.putIfAbsent(ids.group(1), file.getFileName() + ": " + why);
        } catch (IOException error) {
            Log.bad("couldn't read " + file, error);
        }
    }

    private static final List<String> PARTS = List.of("net/minecraft/server/MinecraftServer", "com/mojang/serialization/Codec", "com/mojang/brigadier/CommandDispatcher", "com/mojang/authlib/GameProfile", "com/mojang/logging/LogUtils",
        "io/netty/buffer/ByteBuf", "io/netty/channel/Channel", "io/netty/util/ReferenceCounted", "it/unimi/dsi/fastutil/ints/Int2ObjectMap", "org/joml/Vector3f", "com/google/gson/JsonObject", "com/google/common/collect/ImmutableList", "org/slf4j/Logger", "org/jspecify/annotations/Nullable");

    private static String classpath() throws Exception {
        Path self = Path.of(Mods.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        StringBuilder all = new StringBuilder(self + java.io.File.pathSeparator + System.getProperty("java.class.path"));
        if (Mods.class.getClassLoader() instanceof URLClassLoader game) for (URL part : game.getURLs()) all.append(java.io.File.pathSeparator).append(Path.of(part.toURI()));
        Set<String> there = new HashSet<>(List.of(all.toString().split(java.io.File.pathSeparator)));
        for (String part : PARTS) {
            URL found = Mods.class.getClassLoader().getResource(part + ".class");
            if (found == null || !(found.openConnection() instanceof JarURLConnection jar)) continue;
            String path = Path.of(jar.getJarFileURL().toURI()).toString();
            if (there.add(path)) all.append(java.io.File.pathSeparator).append(path);
        }
        return all.toString();
    }

    static Path compile(Path file) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        hash.update(file.getFileName().toString().getBytes("UTF-8"));
        hash.update(System.getProperty("java.version").getBytes("UTF-8"));
        String classpath = classpath();
        for (String part : classpath.split(java.io.File.pathSeparator)) {
            Path jar = Path.of(part);
            if (Files.isRegularFile(jar)) hash.update((part + Files.size(jar) + Files.getLastModifiedTime(jar)).getBytes("UTF-8"));
        }
        hash.update(Files.readAllBytes(file));
        Path out = cache.resolve(HexFormat.of().formatHex(hash.digest(), 0, 12));
        Path done = out.resolve("done");
        used.add(out);
        if (Files.exists(done) && Files.readString(done, StandardCharsets.ISO_8859_1).equals(sum(out))) return out;

        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        if (javac == null) throw new Broken("this java has no compiler, use the one minecraft comes with");
        Files.createDirectories(out);
        DiagnosticCollector<JavaFileObject> errors = new DiagnosticCollector<>();
        StandardJavaFileManager manager = MANAGER.get();
        boolean ok = javac.getTask(null, manager, errors,
            List.of("-d", out.toString(), "-cp", classpath, "-proc:none", "-g", "-encoding", "UTF-8"),
            null, manager.getJavaFileObjects(file)).call();
        if (!ok) {
            StringBuilder text = new StringBuilder("doesn't compile");
            for (var e : errors.getDiagnostics())
                if (e.getKind() == Diagnostic.Kind.ERROR) text.append("\n  line ").append(e.getLineNumber()).append(": ").append(e.getMessage(null).replace("\n", "\n    "));
            throw new Broken(text.toString());
        }
        Files.writeString(done, sum(out));
        return out;
    }

    private static String sum(Path classes) throws Exception {
        MessageDigest sum = MessageDigest.getInstance("SHA-256");
        try (Stream<Path> files = Files.walk(classes)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".class")).sorted().toList()) sum.update(Files.readAllBytes(file));
        }
        return HexFormat.of().formatHex(sum.digest());
    }

    private static URLClassLoader loader(Path file, Path classes) throws IOException {
        return new URLClassLoader(Crash.LOADER + file.getFileName(), new URL[] {classes.toUri().toURL()}, Mods.class.getClassLoader());
    }

    private static LoadedMod start(Class<?> type, String id, Path file, LoadedMod server) throws Throwable {
        Method load;
        try {
            load = type.getDeclaredMethod("load", Game.class);
        } catch (NoSuchMethodException error) {
            throw new Broken(type.getName() + " needs a void load(Game game)");
        }
        Constructor<?> make = type.getDeclaredConstructor();
        make.setAccessible(true);
        load.setAccessible(true);
        LoadedMod mod = new LoadedMod(id, file, file.getParent(), server != null);
        mod.noises = server == null ? Noises.find(mod) : server.noises;
        mod.written = server == null ? null : server.written;
        Choices.failed.put(file, mod);
        try {
            load.invoke(make.newInstance(), mod);
        } catch (InvocationTargetException error) {
            throw error.getCause();
        }
        for (ModItem item : mod.items) item.check();
        for (ModBlock block : mod.blocks) block.check();
        for (ModRecipe recipe : mod.recipes) recipe.check();
        for (ModOre ore : mod.ores) ore.check();
        for (ModPlant plant : mod.plants) plant.check();
        for (ModMenu menu : mod.menus) menu.check();
        for (ModWindow window : mod.windows) window.check();
        Choices.loaded(mod);
        Choices.failed.remove(file);
        mod.loaded = true;
        return mod;
    }

    static List<LoadedMod> read(Path file, Path classes) throws Throwable {
        URLClassLoader loader = loader(file, classes), second = null;
        List<String> names;
        try (Stream<Path> found = Files.walk(classes)) {
            names = found.map(f -> classes.relativize(f).toString()).filter(f -> f.endsWith(".class"))
                .map(f -> f.substring(0, f.length() - 6).replace('\\', '.').replace('/', '.')).toList();
        }
        List<LoadedMod> made = new ArrayList<>();
        for (String name : names) {
            Class<?> type = Class.forName(name, false, loader);
            Mod info = type.getAnnotation(Mod.class);
            if (info == null) continue;
            String id = info.value();
            if (id.equals("minecraft") || id.equals("daggry")) throw new Broken("a mod can't be called " + id);
            if (!id.matches("[a-z0-9_-]+")) throw new Broken("mod name \"" + id + "\" can only use a-z, 0-9, - and _");
            if (Stream.concat(all.stream().filter(m -> m.file != null && !m.file.equals(file)), made.stream()).anyMatch(m -> m.id.equals(id))) throw new Broken("there's already a mod called " + id);
            LoadedMod mod = start(type, id, file, null);
            if (mod.screen.used && !server()) {
                if (second == null) second = loader(file, classes);
                mod.half = start(Class.forName(name, false, second), id, file, mod);
            }
            made.add(mod);
        }
        if (made.isEmpty()) throw new Broken("no class with @Mod in it");
        return made;
    }

    private static final class Broken extends Exception {
        Broken(String text) {
            super(text);
        }
    }
}
