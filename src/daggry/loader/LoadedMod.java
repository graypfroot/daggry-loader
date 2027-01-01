package daggry.loader;

import daggry.api.BlockBreak;
import daggry.api.BlockClick;
import daggry.api.BlockPlace;
import daggry.api.Chat;
import daggry.api.Command;
import daggry.api.CommandUse;
import daggry.api.CustomBlock;
import daggry.api.Data;
import daggry.api.Game;
import daggry.api.Item;
import daggry.api.Key;
import daggry.api.KeyUse;
import daggry.api.MobClick;
import daggry.api.MobDeath;
import daggry.api.MobHit;
import daggry.api.MobKill;
import daggry.api.Player;
import daggry.api.PlayerDeath;
import daggry.api.PlayerEvent;
import daggry.api.PlayerHurt;
import daggry.api.Recipe;
import daggry.api.Task;
import daggry.api.World;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

final class LoadedMod implements Game {
    final String id;
    final Path file;
    final Path files;
    final List<ModItem> items = new ArrayList<>();
    final List<ModBlock> blocks = new ArrayList<>();
    final List<ModKey> keys = new ArrayList<>();
    final List<ModRecipe> recipes = new ArrayList<>();
    final ModCommand.Node commands = new ModCommand.Node(null);
    final List<Runnable> start = new CopyOnWriteArrayList<>();
    final List<Runnable> ticks = new CopyOnWriteArrayList<>();
    final List<Live.Clock> clocks = new CopyOnWriteArrayList<>();
    final List<Consumer<PlayerEvent>> join = new CopyOnWriteArrayList<>();
    final List<Consumer<PlayerEvent>> leave = new CopyOnWriteArrayList<>();
    final List<Consumer<PlayerEvent>> respawn = new CopyOnWriteArrayList<>();
    private final Map<Class<?>, List<Consumer<?>>> listeners = new ConcurrentHashMap<>();
    volatile boolean off;
    volatile boolean loaded;

    final Map<String, ModCommand> used = new LinkedHashMap<>();

    LoadedMod(String id, Path file, Path mods) {
        this.id = id;
        this.file = file;
        this.files = mods.resolve(id);
    }

    @Override
    public Item item(String path) {
        onlyWhileLoading("make items");
        checkName("item", path);
        ModItem item = new ModItem(this, path);
        items.add(item);
        return item;
    }

    @Override
    public CustomBlock block(String path) {
        onlyWhileLoading("make blocks");
        checkName("block", path);
        ModBlock block = new ModBlock(this, path);
        blocks.add(block);
        return block;
    }

    private void checkName(String kind, String path) {
        if (!path.matches("[a-z0-9_]+")) throw new IllegalArgumentException(kind + " name \"" + path + "\" can only use a-z, 0-9 and _");
        if (items.stream().anyMatch(i -> i.path.equals(path))) throw new IllegalArgumentException("there's already an item called " + path);
        if (blocks.stream().anyMatch(b -> b.path.equals(path))) throw new IllegalArgumentException("there's already a block called " + path);
    }

    static String title(String path) {
        StringBuilder words = new StringBuilder();
        for (String word : path.split("[_-]")) {
            if (word.isEmpty()) continue;
            if (!words.isEmpty()) words.append(' ');
            words.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return words.toString();
    }

    @Override
    public Recipe craft(String item, int count) {
        return recipe(item, count, false);
    }

    @Override
    public void smelt(String from, String to) {
        recipe(to, 1, true).from(from);
    }

    private ModRecipe recipe(String item, int count, boolean furnace) {
        onlyWhileLoading("make recipes");
        String base = item.substring(item.indexOf(':') + 1);
        String name = base;
        for (int n = 2; taken(name); n++) name = base + "_" + n;
        ModRecipe recipe = new ModRecipe(this, name, item, count, furnace);
        recipes.add(recipe);
        return recipe;
    }

    private boolean taken(String name) {
        return recipes.stream().anyMatch(r -> r.id.equals(name));
    }

    @Override
    public Command command(String words, Consumer<CommandUse> run) {
        onlyWhileLoading("make commands");
        ModCommand command = new ModCommand(this, words, run);
        command.addTo(commands);
        used.put(command.words, command);
        return command;
    }

    @Override
    public Key key(String path, String key, Consumer<KeyUse> run) {
        onlyWhileLoading("make keys");
        if (!path.matches("[a-z0-9_]+")) throw new IllegalArgumentException("key name \"" + path + "\" can only use a-z, 0-9 and _");
        if (keys.stream().anyMatch(k -> k.path.equals(path))) throw new IllegalArgumentException("there's already a key called " + path);
        ModKey made = new ModKey(this, path, key, run);
        keys.add(made);
        return made;
    }

    Set<String> takeOver(LoadedMod old) {
        Set<String> later = new TreeSet<>();
        for (ModItem item : List.copyOf(items)) {
            ModItem before = old == null ? null : old.items.stream().filter(i -> i.path.equals(item.path)).findFirst().orElse(null);
            if (before == null) {
                items.remove(item);
                later.add("new item " + item.path);
                continue;
            }
            item.fixed = before.fixed;
            changed(item.path, before.fixed, item.settings(), later);
            Items.swap(item);
        }
        for (ModBlock block : List.copyOf(blocks)) {
            ModBlock before = old == null ? null : old.blocks.stream().filter(b -> b.path.equals(block.path)).findFirst().orElse(null);
            if (before == null) {
                blocks.remove(block);
                later.add("new block " + block.path);
                continue;
            }
            block.fixed = before.fixed;
            changed(block.path, before.fixed, block.settings(), later);
            Blocks.swap(block);
        }
        for (ModKey key : List.copyOf(keys)) {
            if (old == null || old.keys.stream().noneMatch(k -> k.path.equals(key.path))) {
                keys.remove(key);
                later.add("new key " + key.path);
            }
        }
        if (old == null) return later;
        for (ModItem item : old.items) {
            if (items.stream().anyMatch(i -> i.path.equals(item.path))) continue;
            item.use.clear();
            items.add(item);
            if (file != null) later.add("removed item " + item.path);
        }
        for (ModBlock block : old.blocks) {
            if (blocks.stream().anyMatch(b -> b.path.equals(block.path))) continue;
            block.use.clear();
            blocks.add(block);
            if (file != null) later.add("removed block " + block.path);
        }
        for (ModKey key : old.keys) {
            if (keys.stream().anyMatch(k -> k.path.equals(key.path))) continue;
            key.run = null;
            keys.add(key);
            if (file != null) later.add("removed key " + key.path);
        }
        return later;
    }

    private static void changed(String name, Map<String, Object> before, Map<String, Object> now, Set<String> later) {
        now.forEach((what, value) -> {
            if (!java.util.Objects.equals(before.get(what), value)) later.add(name + " " + what);
        });
    }

    void onlyWhileLoading(String what) {
        if (loaded) throw new IllegalStateException("can only " + what + " inside load");
    }

    @Override
    public void onStart(Runnable run) {
        start.add(run);
    }

    @Override
    public void onBlockBreak(Consumer<BlockBreak> run) {
        on(BlockBreak.class, run);
    }

    @Override
    public void onBlockPlace(Consumer<BlockPlace> run) {
        on(BlockPlace.class, run);
    }

    @Override
    public void onBlockClick(Consumer<BlockClick> run) {
        on(BlockClick.class, run);
    }

    @Override
    public void onMobKill(Consumer<MobKill> run) {
        on(MobKill.class, run);
    }

    @Override
    public void onMobDeath(Consumer<MobDeath> run) {
        on(MobDeath.class, run);
    }

    @Override
    public void onMobHit(Consumer<MobHit> run) {
        on(MobHit.class, run);
    }

    @Override
    public void onMobClick(Consumer<MobClick> run) {
        on(MobClick.class, run);
    }

    @Override
    public void onPlayerHurt(Consumer<PlayerHurt> run) {
        on(PlayerHurt.class, run);
    }

    @Override
    public void onPlayerDeath(Consumer<PlayerDeath> run) {
        on(PlayerDeath.class, run);
    }

    @Override
    public void onChat(Consumer<Chat> run) {
        on(Chat.class, run);
    }

    @Override
    public void onJoin(Consumer<PlayerEvent> run) {
        join.add(run);
    }

    @Override
    public void onLeave(Consumer<PlayerEvent> run) {
        leave.add(run);
    }

    @Override
    public void onRespawn(Consumer<PlayerEvent> run) {
        respawn.add(run);
    }

    @Override
    public void onTick(Runnable run) {
        ticks.add(run);
    }

    private <E> void on(Class<E> type, Consumer<E> run) {
        listeners.computeIfAbsent(type, t -> new CopyOnWriteArrayList<>()).add(run);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    <E> List<Consumer<E>> listeners(Class<E> type) {
        return (List) listeners.getOrDefault(type, List.of());
    }

    @Override
    public Task after(double seconds, Runnable run) {
        return clock(seconds, false, run);
    }

    @Override
    public Task every(double seconds, Runnable run) {
        return clock(seconds, true, run);
    }

    private Task clock(double seconds, boolean again, Runnable run) {
        Live.Clock clock = new Live.Clock(seconds, again, loaded, run);
        clocks.add(clock);
        return clock;
    }

    @Override
    public World world(String name) {
        return new Land(this, Live.level(name));
    }

    @Override
    public List<Player> players() {
        List<Player> all = new ArrayList<>();
        for (var player : Live.server().getPlayerList().getPlayers()) all.add(new Person(this, player));
        return all;
    }

    @Override
    public void tell(String text) {
        for (Player player : players()) player.tell(text);
    }

    @Override
    public void run(String command) {
        Live.command(command);
    }

    @Override
    public Data data() {
        return Saves.of(this, "world");
    }

    @Override
    public void log(String text) {
        System.out.println("[" + id + "] " + text);
    }

    void run(String when, Runnable code) {
        if (off) return;
        try {
            code.run();
        } catch (VirtualMachineError error) {
            throw error;
        } catch (Throwable error) {
            off = true;
            Log.bad(id + " broke " + when + ", turned it off", error);
            Crash.Cause cause = Crash.find(error);
            String text = id + " broke " + when + ", turned it off" + (cause == null ? "" : "\n  " + cause.place()) + "\n  " + Crash.describe(error);
            Errors.add(this, text);
            Reload.show(text, true);
        }
    }
}
