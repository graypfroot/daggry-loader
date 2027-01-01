package daggry.loader;

import java.io.InputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class Start {
    static final String MINECRAFT = "26.4.1";

    public static void main(String[] args) throws Throwable {
        if (Agent.jvm == null) stop("this java is missing a part daggry needs, use a normal jdk 25");
        Path server = find();
        if (server == null) stop("put minecraft's server.jar for " + MINECRAFT + " next to " + Agent.jar().getFileName() + " and start again.\nyou get it from https://www.minecraft.net/download/server");
        Agent.jvm.appendToSystemClassLoaderSearch(new JarFile(server.toFile()));
        checkVersion();
        Class.forName("net.minecraft.bundler.Main").getMethod("main", String[].class).invoke(null, (Object) args);
    }

    private static Path find() throws Exception {
        Path here = Path.of("").toAbsolutePath(), named = here.resolve("server.jar"), us = Agent.jar().toRealPath();
        if (isServer(named, us)) return named;
        List<Path> jars;
        try (Stream<Path> files = Files.list(here)) {
            jars = files.filter(file -> file.toString().endsWith(".jar")).sorted().toList();
        }
        for (Path jar : jars) if (isServer(jar, us)) return jar;
        return null;
    }

    private static boolean isServer(Path file, Path us) throws IOException {
        if (!Files.isRegularFile(file) || file.toRealPath().equals(us)) return false;
        try (JarFile jar = new JarFile(file.toFile())) {
            return jar.getEntry("net/minecraft/bundler/Main.class") != null;
        } catch (IOException broken) {
            return false;
        }
    }

    static void checkVersion() {
        try (InputStream in = ClassLoader.getSystemResourceAsStream("version.json")) {
            if (in == null) return;
            Matcher id = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"").matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            if (id.find() && !id.group(1).equals(MINECRAFT)) stop("this daggry-loader is for minecraft " + MINECRAFT + ", but the server.jar is " + id.group(1) + ".\nnothing was started, so your world is safe.");
        } catch (IOException error) {
            Log.bad("couldn't read the minecraft version", error);
        }
    }

    private static void stop(String why) {
        Log.bad(why, null);
        System.exit(1);
    }
}
