package daggry.loader;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.sounds.SoundEvent;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;

final class Noises {
    interface Source {
        InputStream open() throws IOException;
    }

    record Noise(Path file, Ogg about) {}

    private static final Map<String, Float> PITCH = Map.of("break", 0.8F, "place", 0.8F, "step", 1F, "hit", 0.5F, "fall", 0.75F);
    private static final Map<String, String> SUBTITLES = Map.of("break", "break", "place", "place", "step", "footsteps", "hit", "hit", "fall", "footsteps");
    private static final Pattern OTHER = Pattern.compile("(?i).*\\.(mp3|wav|flac|m4a|aac|wma|opus|aiff?|midi?)");
    private static final int LONG = 15, SHORT = 2;
    private static final Set<String> told = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, LoadedMod> music = new ConcurrentHashMap<>();

    static boolean own(String sound) {
        return Objects.requireNonNull(sound, "got null instead of a sound like \"block.bell.use\" or \"ding.ogg\"").toLowerCase(Locale.ROOT).endsWith(".ogg");
    }

    static String clean(String file) {
        String name = file.replace('\\', '/').toLowerCase(Locale.ROOT);
        return name.substring(0, name.length() - 4).replaceAll("[^a-z0-9/._-]", "_");
    }

    static Map<String, Noise> find(LoadedMod mod) {
        Map<String, Noise> found = new TreeMap<>();
        Errors.clear(mod.files);
        told.removeIf(one -> one.startsWith(mod.id + ": there's no "));
        if (!Files.isDirectory(mod.files)) return found;
        try (Stream<Path> files = Files.walk(mod.files)) {
            for (Path file : files.sorted().toList()) {
                if (!own(file.toString()) || file.getFileName().toString().startsWith(".") || !Files.isRegularFile(file)) continue;
                Ogg about = Ogg.read(file);
                Noise same = found.putIfAbsent(clean(mod.files.relativize(file).toString()), new Noise(file, about));
                if (about.problem() != null) bad(mod, mod.files, file.getFileName() + " can't be played, " + about.problem(), file + Reload.stamp(file));
                if (same != null) bad(mod, mod.files, same.file.getFileName() + " and " + file.getFileName() + " have the same name for minecraft, rename one of them", file.toString());
            }
        } catch (IOException | UncheckedIOException error) {
            Log.bad("couldn't read " + mod.files, error);
        }
        return found;
    }

    private static void bad(LoadedMod mod, Path where, String what, String key) {
        String text = mod.id + ": " + what;
        Errors.add(where, text);
        if (!told.add(mod.id + ": " + key)) return;
        Log.bad(text, null);
        Side.now.show(text, true);
    }

    static void refresh(LoadedMod mod) {
        mod.noises = find(mod);
        if (mod.half != null) mod.half.noises = mod.noises;
    }

    private static boolean there(LoadedMod mod, String name) {
        return fine(mod.noises.get(name)) || fine(mod.noises.get(name + "_0"));
    }

    private static boolean has(LoadedMod mod, String name) {
        return mod.noises.containsKey(name) || mod.noises.containsKey(name + "_0");
    }

    private static boolean fine(Noise noise) {
        return noise != null && noise.about.problem() == null;
    }

    static String check(LoadedMod mod, String sound) {
        if (!own(sound) && OTHER.matcher(sound).matches()) throw new IllegalArgumentException("minecraft can only play .ogg files, convert " + sound + " to one");
        if (own(sound)) {
            String name = clean(sound);
            if (!has(mod, name)) missing(mod, "there's no " + mod.id + "/" + sound);
            return mod.id + ":" + name;
        }
        String id = ModRecipe.full(sound);
        LoadedMod other = Mods.byId(id.substring(0, id.indexOf(':')));
        return other != null && there(other, id.substring(id.indexOf(':') + 1)) ? id : null;
    }

    private static void missing(LoadedMod mod, String what) {
        if (told.contains(mod.id + ": " + what)) return;
        Crash.Cause cause = Crash.find(new Throwable());
        if (!Mods.server()) bad(mod, mod.files, what + (cause == null ? "" : ", " + cause.place()), what);
        else if (told.add(mod.id + ": " + what)) Log.say(mod.id + ": " + what + " here, players who have it still hear it");
    }

    static Holder<SoundEvent> of(LoadedMod mod, String sound) {
        String own = check(mod, sound);
        return own == null ? known(mod, sound) : Holder.direct(Bits.noise(own));
    }

    private static Holder<SoundEvent> known(LoadedMod mod, String sound) {
        try {
            return Bits.sound(sound);
        } catch (IllegalArgumentException wrong) {
            throw new IllegalArgumentException(none(mod, sound));
        }
    }

    private static String plain(LoadedMod mod, String sound) {
        return sound.replaceFirst("^(minecraft|" + mod.id + "):", "");
    }

    private static String none(LoadedMod mod, String sound) {
        String name = plain(mod, sound);
        return "no sound called " + sound + (name.contains(":") ? "" : ", for your own file write \"" + name + ".ogg\"");
    }

    static void unknown(ModBlock block, String sound) {
        LoadedMod mod = block.mod;
        var key = Bits.key(sound);
        String what = key != null && BuiltInRegistries.SOUND_EVENT.containsKey(key) ? sound + " is only one sound, use sound(\"break\", \"" + plain(mod, sound) + "\") or a name like \"stone\"" : none(mod, sound), full = block.id() + ": " + what;
        told.remove(mod.id + ": " + full);
        if (block.has("sound") && has(mod, clean(plain(mod, sound) + ".ogg"))) bad(mod, mod.file, block.path + ": " + what, full);
        else if (told.add(full)) Log.bad(full, null);
    }

    static String id(LoadedMod mod, String sound) {
        String own = check(mod, sound);
        if (own != null) return own;
        known(mod, sound);
        return ModRecipe.full(sound);
    }

    private static Ogg about(LoadedMod mod, String sound) {
        if (!own(sound)) return null;
        Noise noise = mod.noises.getOrDefault(clean(sound), mod.noises.get(clean(sound) + "_0"));
        return noise == null ? null : noise.about;
    }

    static boolean follows(LoadedMod mod, String sound) {
        Ogg about = about(mod, sound);
        return about != null && about.seconds() > SHORT;
    }

    static void placed(LoadedMod mod, String sound) {
        Ogg about = about(mod, sound);
        if (about != null && about.stereo() && told.add(mod.id + ": stereo " + sound)) Log.say(mod.id + ": " + sound + " is stereo, minecraft plays those equally loud for everyone who's close. save it as mono to hear where it comes from");
    }

    static float volume(double volume) {
        return (float) ModItem.within("volume", volume, 0, 100);
    }

    static float pitch(double pitch) {
        return (float) ModItem.within("pitch", pitch, 0.5, 2);
    }

    static void music(LoadedMod mod, UUID player, String id) {
        if (id == null) music.remove(player);
        else music.put(player, mod);
    }

    static void quiet(LoadedMod mod) {
        MinecraftServer server = Live.current();
        for (var one : music.entrySet()) {
            if (one.getValue() != mod || !music.remove(one.getKey(), mod) || server == null) continue;
            var player = server.getPlayerList().getPlayer(one.getKey());
            if (player != null && Hello.friend(one.getKey())) player.connection.send(Wire.down("music"));
        }
    }

    static SoundEvent block(ModBlock block, String event) {
        return block.noises().containsKey(event) ? Bits.noise(name(block, event)) : null;
    }

    private static String name(ModBlock block, String event) {
        return block.mod.id + ":/" + block.path + "/" + event;
    }

    static void blocks(LoadedMod mod) {
        for (ModBlock block : mod.blocks) for (var one : Map.copyOf(block.sounds).entrySet()) {
            try {
                id(mod, one.getValue());
            } catch (IllegalArgumentException wrong) {
                told.remove(mod.id + ": " + block.path + one.getKey());
                bad(mod, mod.file, block.path + ": " + wrong.getMessage(), block.path + one.getKey());
                block.sounds.remove(one.getKey());
            }
        }
    }

    private static JsonObject sound(String name, boolean event, boolean stream, float pitch) {
        JsonObject one = new JsonObject();
        one.addProperty("name", name);
        if (event) one.addProperty("type", "event");
        if (stream) one.addProperty("stream", true);
        if (pitch != 1) one.addProperty("pitch", pitch);
        return one;
    }

    private static void put(JsonObject all, String name, String subtitle, JsonArray sounds) {
        JsonObject event = new JsonObject();
        if (subtitle != null) event.addProperty("subtitle", subtitle);
        event.add("sounds", sounds);
        all.add(name, event);
    }

    static void pack(LoadedMod mod, JsonObject names, BiConsumer<String, String> text, BiConsumer<String, Source> file) {
        JsonObject all = new JsonObject();
        Map<String, JsonArray> groups = new TreeMap<>();
        mod.noises.forEach((name, noise) -> {
            if (!fine(noise)) return;
            JsonArray sounds = new JsonArray();
            sounds.add(sound(mod.id + ":" + name, false, noise.about.seconds() > LONG, 1));
            groups.put(name, sounds);
            file.accept("sounds/" + name + ".ogg", () -> new ByteArrayInputStream(Files.readAllBytes(noise.file)));
        });
        for (String name : List.copyOf(groups.keySet())) {
            String base = name.replaceFirst("_[0-9]+$", "");
            if (!base.equals(name) && !mod.noises.containsKey(base) && mod.noises.containsKey(base + "_0")) groups.computeIfAbsent(base, b -> new JsonArray()).addAll(groups.get(name));
        }
        groups.forEach((name, sounds) -> {
            String base = name.replaceFirst("_[0-9]+$", ""), said = mod.subtitles.getOrDefault(name, mod.subtitles.getOrDefault(base, LoadedMod.title(base.substring(base.lastIndexOf('/') + 1)))), key = "subtitles." + mod.id + "." + name;
            if (!said.isEmpty()) names.addProperty(key, said);
            put(all, name, said.isEmpty() ? null : key, sounds);
        });
        blocks(mod);
        for (ModBlock block : mod.blocks) block.noises().forEach((event, sound) -> {
            JsonArray one = new JsonArray();
            one.add(sound(id(mod, sound), true, false, 1 / (PITCH.get(event) * Bits.pitch(block))));
            put(all, name(block, event).substring(mod.id.length() + 1), "subtitles.block.generic." + SUBTITLES.get(event), one);
        });
        if (all.size() > 0) text.accept("sounds", all.toString());
    }
}
