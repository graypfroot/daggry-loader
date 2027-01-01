package daggry.loader;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

final class Reload {
    private static final int EVERY = 400;
    static volatile boolean on;
    private static String pictures;
    private static String data;

    static void watch() {
        on = true;
        pictures = pictures();
        data = data();
        Map<Path, String> first = Mods.seen;
        Thread thread = new Thread(() -> watch(first), "daggry reload");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    static Map<Path, String> look() throws IOException {
        Map<Path, String> found = new HashMap<>();
        if (!Files.isDirectory(Mods.dir)) return found;
        try (Stream<Path> files = Files.walk(Mods.dir)) {
            for (Path file : files.toList()) {
                String stamp = stamp(file);
                if (stamp != null) found.put(file, stamp);
            }
        } catch (java.io.UncheckedIOException error) {
            throw error.getCause();
        }
        return found;
    }

    private static String stamp(Path file) {
        try {
            BasicFileAttributes about = Files.readAttributes(file, BasicFileAttributes.class);
            return about.isRegularFile() ? about.lastModifiedTime().toMillis() + " " + about.size() : null;
        } catch (IOException gone) {
            return null;
        }
    }

    private static void watch(Map<Path, String> known) {
        Map<Path, String> last = known;
        if (!known.isEmpty()) Mods.tidy();
        while (true) {
            try {
                Thread.sleep(EVERY);
                Map<Path, String> now = look();
                if (now.equals(last) && !now.equals(known)) {
                    Set<Path> changed = new TreeSet<>();
                    for (Path file : both(known, now)) if (!Objects.equals(known.get(file), now.get(file))) changed.add(file);
                    known = now;
                    change(changed);
                }
                last = now;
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
        Minecraft game = Minecraft.getInstance();
        CompletableFuture<CompletableFuture<?>> done = new CompletableFuture<>();
        game.execute(() -> {
            try {
                for (Path file : sources) swap(file, compiled.get(file));
                done.complete(refresh(game));
            } catch (Throwable error) {
                done.completeExceptionally(error);
            }
        });
        done.get(60, TimeUnit.SECONDS).get(60, TimeUnit.SECONDS);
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
        Set<String> kept = new HashSet<>();
        for (LoadedMod mod : fresh) kept.add(mod.id);
        for (LoadedMod old : Mods.all) {
            if (!file.equals(old.file) || kept.contains(old.id)) continue;
            LoadedMod empty = new LoadedMod(old.id, null, Mods.dir);
            empty.takeOver(old);
            empty.loaded = true;
            old.off = true;
            if (empty.items.isEmpty() && empty.blocks.isEmpty() && empty.keys.isEmpty()) Mods.all.remove(old);
            else Mods.all.set(Mods.all.indexOf(old), empty);
            tell(old.id + " removed", false);
        }
        for (LoadedMod mod : fresh) {
            LoadedMod old = Mods.byId(mod.id);
            Set<String> later = mod.takeOver(old);
            if (old == null) {
                Mods.all.add(mod);
            } else {
                Mods.all.set(Mods.all.indexOf(old), mod);
                old.off = true;
            }
            Mods.failed.remove(mod.id);
            if (!later.isEmpty()) Mods.failed.put(mod.id, "restart the game to load everything in " + file.getFileName());
            tell(mod.id + (old == null || old.file == null ? " loaded" : " reloaded") + (later.isEmpty() ? "" : ", restart the game for: " + String.join(", ", later)), false);
            for (Runnable run : mod.start) mod.run("while it was reloading", run);
        }
    }

    private static CompletableFuture<?> refresh(Minecraft game) {
        List<CompletableFuture<?>> waiting = new ArrayList<>();
        String newData = data(), newPictures = pictures();
        var server = game.getSingleplayerServer();
        if (!newData.equals(data) && server != null) {
            waiting.add(CompletableFuture.supplyAsync(() -> server.reloadResources(server.getPackRepository().getSelectedIds()), server)
                .thenCompose(reload -> reload)
                .thenRunAsync(() -> server.getPlayerList().getPlayers().forEach(server.getCommands()::sendCommands), server));
        }
        if (!newPictures.equals(pictures)) waiting.add(game.reloadResourcePacks());
        data = newData;
        pictures = newPictures;
        return CompletableFuture.allOf(waiting.toArray(CompletableFuture[]::new));
    }

    private static String data() {
        StringBuilder all = new StringBuilder();
        for (LoadedMod mod : Mods.all) {
            all.append(mod.id).append('\n');
            for (ModRecipe recipe : mod.recipes) all.append(recipe.id).append(recipe.json()).append('\n');
            for (ModBlock block : mod.blocks) all.append(block.path).append(block.drops).append(block.tool).append(block.level).append(block.like).append('\n');
            for (ModCommand command : mod.used.values()) all.append(command.words).append(command.cheats).append('\n');
        }
        return all.toString();
    }

    private static String pictures() {
        StringBuilder all = new StringBuilder();
        for (LoadedMod mod : Mods.all) {
            all.append(mod.id).append('\n');
            for (ModItem item : mod.items) all.append(item.path).append(item.name).append(item.texture).append(stamp(item.texture)).append('\n');
            for (ModBlock block : mod.blocks) {
                all.append(block.path).append(block.name);
                block.textures.forEach((side, file) -> all.append(side).append(file).append(stamp(file)));
                all.append('\n');
            }
            for (ModKey key : mod.keys) all.append(key.path).append(key.name).append('\n');
        }
        return all.toString();
    }

    private static void tell(String text, boolean bad) {
        if (bad) Log.bad(text, null);
        else Log.say(text);
        show(text, bad);
    }

    static void show(String text, boolean bad) {
        if (!on) return;
        Minecraft game = Minecraft.getInstance();
        game.execute(() -> {
            if (game.player == null) return;
            var line = Component.literal(text.replace("\r", ""));
            game.player.sendSystemMessage(bad ? line.withStyle(ChatFormatting.RED) : line);
        });
    }
}
