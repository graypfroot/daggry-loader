package daggry.loader;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

final class Reload {
    enum When { NOW, ASK, LATER }

    private static final int EVERY = 400;
    private static boolean watching;
    private static volatile boolean asked;
    private static volatile Map<Path, String> known = Map.of();
    private static String pictures;
    private static String data;
    private static final Set<Path> again = ConcurrentHashMap.newKeySet();
    private static final Set<String> swapped = ConcurrentHashMap.newKeySet();

    static synchronized void watch() {
        if (watching) return;
        watching = true;
        pictures = pictures();
        data = data();
        known = Mods.seen;
        Thread thread = new Thread(Reload::run, "daggry reload");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    static Collection<Path> ask() {
        try {
            Set<Path> changed = changed(known, look());
            if (!changed.isEmpty()) asked = true;
            return changed;
        } catch (IOException error) {
            Log.bad("couldn't read " + Mods.dir, error);
            return List.of();
        }
    }

    static void again(Path file, boolean now) {
        if (now) {
            again.add(file);
            return;
        }
        Map<Path, String> old = new HashMap<>(known);
        old.put(file, "");
        known = old;
    }

    private static Set<Path> changed(Map<Path, String> before, Map<Path, String> now) {
        Set<Path> changed = new TreeSet<>();
        for (Path file : both(before, now)) if (!Objects.equals(before.get(file), now.get(file))) changed.add(file);
        return changed;
    }

    static Map<Path, String> look() throws IOException {
        Map<Path, String> found = new HashMap<>();
        if (!Files.isDirectory(Mods.dir)) return found;
        try (Stream<Path> files = Files.walk(Mods.dir)) {
            for (Path file : files.toList()) {
                if (!file.toString().endsWith(Mods.dir.equals(file.getParent()) ? ".java" : ".png") && (Mods.dir.equals(file.getParent()) || !Noises.own(file.toString()))) continue;
                String stamp = stamp(file);
                if (stamp != null) found.put(file, stamp);
            }
        } catch (java.io.UncheckedIOException error) {
            throw error.getCause();
        }
        return found;
    }

    static String stamp(Path file) {
        try {
            BasicFileAttributes about = Files.readAttributes(file, BasicFileAttributes.class);
            return about.isRegularFile() ? about.lastModifiedTime().toMillis() + " " + about.size() : null;
        } catch (IOException gone) {
            return null;
        }
    }

    private static void run() {
        Map<Path, String> last = known, told = known;
        if (!known.isEmpty()) Mods.tidy();
        while (true) {
            try {
                Thread.sleep(EVERY);
                Choices.look();
                Set<Path> wanted = Set.copyOf(again);
                if (again.removeAll(wanted)) change(wanted);
                Map<Path, String> now = look();
                boolean settled = now.equals(last);
                last = now;
                if (!settled || now.equals(known)) continue;
                When when = Side.now.when();
                if (when == When.NOW || asked && when == When.ASK) {
                    Set<Path> changed = changed(known, now);
                    asked = false;
                    known = now;
                    told = now;
                    change(changed);
                } else if (!now.equals(told)) {
                    String files = changed(told, now).stream().map(file -> file.getFileName().toString()).collect(Collectors.joining(", "));
                    told = now;
                    tell(files + " changed, " + (when == When.ASK ? "/daggry reload loads it" : "it loads when you leave this server"), false);
                }
            } catch (InterruptedException stop) {
                return;
            } catch (IOException busy) {
                last = known;
            } catch (Throwable error) {
                Log.bad("live reload had a problem", error);
            }
        }
    }

    private static Set<Path> both(Map<Path, String> a, Map<Path, String> b) {
        Set<Path> all = new HashSet<>(a.keySet());
        all.addAll(b.keySet());
        return all;
    }

    private static void change(Set<Path> changed) throws Exception {
        for (var mods : List.of(Mods.all, Choices.failed.values())) for (LoadedMod mod : mods) if (changed.stream().anyMatch(file -> file.startsWith(mod.files) && Noises.own(file.toString()))) Noises.refresh(mod);
        Map<Path, Path> compiled = new HashMap<>();
        List<Path> sources = new ArrayList<>();
        for (Path file : changed) {
            if (!Mods.dir.equals(file.getParent()) || !file.toString().endsWith(".java")) continue;
            try {
                if (Files.exists(file)) compiled.put(file, Mods.compile(file));
                sources.add(file);
            } catch (Throwable error) {
                Errors.set(file, Mods.problem(file, error));
                tell(Mods.problem(file, error), true);
            }
        }
        MinecraftServer server = Live.current();
        Executor on = server != null && server.isRunning() ? server : Side.now.main();
        CompletableFuture.runAsync(() -> {
            if (server != null && server.isRunning()) for (ServerLevel level : server.getAllLevels()) Spots.finish(level);
            swapped.clear();
            Groups.told.clear();
            for (Path file : sources) if (!compiled.containsKey(file)) swap(file, null);
            for (Path file : sources) if (compiled.containsKey(file)) swap(file, compiled.get(file));
            if (!sources.isEmpty()) Growing.changed();
        }, on).thenComposeAsync(done -> refresh(), Side.now.main()).get(60, TimeUnit.SECONDS);
    }

    private static void swap(Path file, Path classes) {
        List<LoadedMod> fresh = List.of();
        if (classes != null) {
            try {
                fresh = Mods.read(file, classes);
            } catch (Throwable error) {
                Errors.set(file, Mods.problem(file, error));
                tell(Mods.problem(file, error), true);
                return;
            }
        }
        Errors.clear(file);
        if (classes == null) Choices.failed.remove(file);
        Set<String> kept = new HashSet<>();
        for (LoadedMod mod : fresh) kept.add(mod.id);
        for (LoadedMod old : Mods.all) {
            if (!file.equals(old.file) || kept.contains(old.id)) continue;
            LoadedMod empty = new LoadedMod(old.id, null, Mods.dir, false);
            empty.takeOver(old);
            empty.loaded = true;
            old.stop();
            Track.unhide(old);
            Opened.close(old);
            if (empty.items.isEmpty() && empty.blocks.isEmpty() && empty.keys.isEmpty()) Mods.all.remove(old);
            else Mods.all.set(Mods.all.indexOf(old), empty);
            tell(old.id + " removed", false);
        }
        for (LoadedMod mod : fresh) {
            LoadedMod old = Mods.byId(mod.id);
            Set<String> later = mod.takeOver(old);
            swapped.add(mod.id);
            if (old == null) {
                Mods.all.add(mod);
            } else {
                Mods.all.set(Mods.all.indexOf(old), mod);
                old.stop();
                Track.unhide(old);
                Opened.close(old);
            }
            Mods.failed.remove(mod.id);
            if (!later.isEmpty()) Mods.failed.put(mod.id, "restart the game to load everything in " + file.getFileName());
            Choices.finish(mod);
            Noises.blocks(mod);
            tell(mod.id + (old == null || old.file == null ? " loaded" : " reloaded") + (later.isEmpty() ? "" : ", restart the game for: " + String.join(", ", later)), false);
            for (Runnable run : mod.start) mod.run("while it was reloading", run);
            if (Live.current() != null) for (Runnable run : mod.open) mod.run("while it was reloading", run);
        }
        Errors.tidy();
        Packets.refresh();
        Spots.reloaded();
    }

    private static CompletableFuture<Void> refresh() {
        List<CompletableFuture<?>> waiting = new ArrayList<>();
        String newData = data(), newPictures = pictures();
        MinecraftServer server = Live.current();
        if (!newData.equals(data) && server != null) {
            waiting.add(CompletableFuture.supplyAsync(() -> server.reloadResources(server.getPackRepository().getSelectedIds()), server)
                .thenCompose(reload -> reload)
                .thenRunAsync(() -> server.getPlayerList().getPlayers().forEach(server.getCommands()::sendCommands), server));
        }
        if (!newPictures.equals(pictures)) {
            Set<String> later = new TreeSet<>();
            for (LoadedMod mod : Mods.all) if (mod.file != null && !swapped.contains(mod.id)) for (ModBlock block : mod.blocks) if (block.settings().containsKey(ModBlock.CLEAR) != block.fixed(ModBlock.CLEAR)) later.add(block.path + " " + ModBlock.CLEAR);
            if (!later.isEmpty()) tell("restart the game for: " + String.join(", ", later), false);
            waiting.add(Side.now.pictures());
        }
        data = newData;
        pictures = newPictures;
        return CompletableFuture.allOf(waiting.toArray(CompletableFuture[]::new));
    }

    private static String data() {
        StringBuilder all = new StringBuilder();
        for (LoadedMod mod : Mods.all) {
            all.append(mod.id).append('\n');
            for (ModRecipe recipe : mod.recipes) all.append(recipe.id).append(recipe.json()).append('\n');
            for (ModItem item : mod.items) all.append(item.path).append(item.like()).append((Object) item.get("fuel")).append(item.breaks()).append((Object) item.get("stack size")).append((Object) item.get("repair")).append((Object) item.get("leftover")).append('\n');
            for (ModBlock block : mod.blocks) all.append(block.path).append((Object) block.get("fuel")).append(block.drops).append((Object) block.get("tool")).append((Object) block.get("tool level")).append(block.like()).append(block.has("silkTouch")).append(block.has("fortune")).append((Object) block.get("grows on")).append('\n');
            for (ModCommand command : mod.used.values()) all.append(command.words).append(command.cheats).append('\n');
        }
        return all.toString();
    }

    private static String pictures() {
        StringBuilder all = new StringBuilder();
        for (LoadedMod mod : Mods.all) {
            all.append(mod.id).append('\n');
            for (ModItem item : mod.items) {
                all.append(item.path).append(item.name).append(item.like()).append(item.held()).append(item.texture).append(stamp(item.texture)).append(item.worn);
                if (item.worn != null) all.append(stamp(item.worn));
                for (String state : Shapes.states(item)) all.append(stamp(Shapes.picture(item, state)));
                all.append('\n');
            }
            for (ModBlock block : mod.blocks) {
                all.append(block.path).append(block.name);
                all.append(block.like()).append(block.pictures()).append(block.noises());
                for (Path file : block.files()) all.append(file).append(stamp(file));
                all.append('\n');
            }
            for (ModKey key : mod.keys) all.append(key.path).append(key.name).append('\n');
            mod.noises.forEach((name, noise) -> all.append(name).append(stamp(noise.file())));
            all.append(new java.util.TreeMap<>(mod.subtitles)).append('\n');
        }
        return all.toString();
    }

    static void tell(String text, boolean bad) {
        if (bad) Log.bad(text, null);
        else Log.say(text);
        Side.now.show(text, bad);
    }
}
