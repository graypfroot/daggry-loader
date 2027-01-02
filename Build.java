import java.io.OutputStream;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.regex.*;
import java.util.stream.Stream;
import javax.tools.ToolProvider;

class Build {
    static final String MINECRAFT = "26.4.1";

    public static void main(String[] args) throws Exception {
        Path here = Path.of("").toAbsolutePath();
        Path api = here.resolveSibling("daggry-api");
        Path game = args.length > 0 ? Path.of(args[0]) : gameDir();
        Path version = game.resolve("versions").resolve(MINECRAFT);
        if (!Files.exists(version.resolve(MINECRAFT + ".jar"))) throw new Exception("open " + MINECRAFT + " in the minecraft launcher once first");

        List<String> libs = new ArrayList<>(List.of(version.resolve(MINECRAFT + ".jar").toString()));
        Matcher m = Pattern.compile("\"path\":\\s*\"([^\"]+\\.jar)\"").matcher(Files.readString(version.resolve(MINECRAFT + ".json")));
        while (m.find()) libs.add(game.resolve("libraries").resolve(m.group(1)).toString());

        Path out = here.resolve("build");
        if (Files.exists(out)) try (Stream<Path> old = Files.walk(out)) {
            for (Path p : old.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
        }
        Path apiOut = out.resolve("api"), loaderOut = out.resolve("loader");
        compile(api.resolve("src"), apiOut, "");
        libs.add(apiOut.toString());
        Path shapes = shapes(here.resolve("shapes.txt"), here.resolve("src/daggry/loader/Real.java"), out.resolve("shapes"));
        compile(here.resolve("src"), loaderOut, String.join(java.io.File.pathSeparator, libs), shapes);

        Manifest plain = new Manifest();
        plain.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        jar(out.resolve("daggry-api.jar"), plain, apiOut);
        Manifest agent = new Manifest(plain);
        agent.getMainAttributes().putValue("Premain-Class", "daggry.loader.Agent");
        agent.getMainAttributes().putValue("Launcher-Agent-Class", "daggry.loader.Agent");
        agent.getMainAttributes().put(Attributes.Name.MAIN_CLASS, "daggry.loader.Start");
        jar(out.resolve("daggry-loader.jar"), agent, apiOut, loaderOut);
        System.out.println("daggry-loader.jar, " + Files.size(out.resolve("daggry-loader.jar")) / 1024 + " KB");
        installer(here.resolve("installer"), out);
    }

    static void installer(Path from, Path out) throws Exception {
        if (System.getenv("WINDIR") == null) return;
        Path csc = Path.of(System.getenv("WINDIR"), "Microsoft.NET", "Framework64", "v4.0.30319", "csc.exe");
        if (!Files.exists(csc)) return;
        Path exe = out.resolve("daggry-installer.exe");
        List<String> command = new ArrayList<>(List.of(csc.toString(), "/nologo", "/target:winexe", "/optimize", "/out:" + exe,
            "/win32icon:" + from.resolve("icon.ico"), "/resource:" + out.resolve("daggry-loader.jar") + ",daggry-loader.jar"));
        for (String dll : List.of("System", "System.Core", "System.Drawing", "System.Windows.Forms", "System.Web.Extensions")) command.add("/r:" + dll + ".dll");
        command.add(from.resolve("Installer.cs").toString());
        if (new ProcessBuilder(command).inheritIO().start().waitFor() != 0) System.exit(1);
        System.out.println("daggry-installer.exe, " + Files.size(exe) / 1024 + " KB");
    }

    static Path gameDir() {
        String os = System.getProperty("os.name").toLowerCase(), home = System.getProperty("user.home");
        if (os.contains("win")) return Path.of(System.getenv("APPDATA"), ".minecraft");
        return os.contains("mac") ? Path.of(home, "Library/Application Support/minecraft") : Path.of(home, ".minecraft");
    }

    static Path shapes(Path list, Path real, Path to) throws Exception {
        String text = Files.readString(real);
        Files.createDirectories(to);
        for (String line : Files.readAllLines(list)) {
            String[] shape = line.split(" ", 3);
            Files.writeString(to.resolve("Real" + shape[0] + ".java"), text.replace("class Real extends Block", "class Real" + shape[0] + " extends net.minecraft.world.level.block." + shape[1])
                .replace("Real(Properties properties)", "Real" + shape[0] + "(Properties properties)").replace("super(properties)", "super(" + shape[2] + ")"));
        }
        return to;
    }

    static void compile(Path src, Path out, String cp, Path... more) throws Exception {
        List<String> args = new ArrayList<>(List.of("-d", out.toString(), "-cp", cp, "-proc:none", "--release", "25"));
        List<Path> all = new ArrayList<>(List.of(more));
        all.add(src);
        for (Path dir : all) try (Stream<Path> files = Files.walk(dir)) {
            files.map(Path::toString).filter(f -> f.endsWith(".java")).forEach(args::add);
        }
        if (ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)) != 0) System.exit(1);
    }

    static void jar(Path file, Manifest manifest, Path... dirs) throws Exception {
        try (OutputStream raw = Files.newOutputStream(file); JarOutputStream jar = new JarOutputStream(raw, manifest)) {
            for (Path dir : dirs) try (Stream<Path> files = Files.walk(dir)) {
                for (Path f : files.filter(Files::isRegularFile).sorted().toList()) {
                    jar.putNextEntry(new JarEntry(dir.relativize(f).toString().replace('\\', '/')));
                    Files.copy(f, jar);
                }
            }
        }
    }
}
