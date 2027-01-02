package daggry.loader;

import daggry.api.BlockBreak;
import daggry.api.BlockClick;
import daggry.api.BlockPlace;
import daggry.api.Chat;
import daggry.api.Client;
import daggry.api.Command;
import daggry.api.CommandUse;
import daggry.api.CustomBlock;
import daggry.api.Data;
import daggry.api.Game;
import daggry.api.Item;
import daggry.api.Key;
import daggry.api.KeyUse;
import daggry.api.Menu;
import daggry.api.Message;
import daggry.api.MobClick;
import daggry.api.MobDeath;
import daggry.api.MobHit;
import daggry.api.MobKill;
import daggry.api.Ore;
import daggry.api.Packet;
import daggry.api.Plant;
import daggry.api.Player;
import daggry.api.PlayerClick;
import daggry.api.PlayerDeath;
import daggry.api.PlayerEvent;
import daggry.api.PlayerHurt;
import daggry.api.PlayerMove;
import daggry.api.Recipe;
import daggry.api.Setting;
import daggry.api.Slots;
import daggry.api.Task;
import daggry.api.Window;
import daggry.api.World;

import net.minecraft.world.level.Level;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

final class LoadedMod implements Game {
    final String id;
    final Path file;
    final Path files;
    final boolean client;
    final ModClient screen = new ModClient(this);
    volatile LoadedMod half;
    final List<ModItem> items = new ArrayList<>();
    final List<ModBlock> blocks = new ArrayList<>();
    final Map<String, ModBlock> named = new HashMap<>();
    final List<ModKey> keys = new ArrayList<>();
    final List<ModRecipe> recipes = new ArrayList<>();
    final List<ModOre> ores = new ArrayList<>();
    final List<ModPlant> plants = new ArrayList<>();
    final List<ModMenu> menus = new ArrayList<>();
    final List<ModWindow> windows = new ArrayList<>();
    final List<ModSetting> settings = new ArrayList<>();
    volatile SettingsFile written;
    String tried;
    final Map<String, String> subtitles = new ConcurrentHashMap<>();
    volatile Map<String, Noises.Noise> noises = Map.of();
    final ModCommand.Node commands = new ModCommand.Node(null);
    final List<Runnable> start = new CopyOnWriteArrayList<>();
    final Map<UUID, Track.Hide> hides = new ConcurrentHashMap<>();
    final List<Runnable> open = new CopyOnWriteArrayList<>();
    final List<Runnable> close = new CopyOnWriteArrayList<>();
    final List<Runnable> ticks = new CopyOnWriteArrayList<>();
    final List<Letter<Message>> letters = new CopyOnWriteArrayList<>();
    final Map<String, List<Consumer<Packet>>> packets = new ConcurrentHashMap<>();
    final List<Live.Clock> clocks = new CopyOnWriteArrayList<>();
    final List<Consumer<PlayerEvent>> join = new CopyOnWriteArrayList<>();
    final List<Consumer<PlayerEvent>> leave = new CopyOnWriteArrayList<>();
    final List<Consumer<PlayerEvent>> respawn = new CopyOnWriteArrayList<>();
    private final Map<Class<?>, List<Consumer<?>>> listeners = new ConcurrentHashMap<>();
    volatile boolean off;
    volatile boolean stopped;
    volatile boolean loaded;

    final Map<String, ModCommand> used = new LinkedHashMap<>();

    LoadedMod(String id, Path file, Path mods, boolean client) {
        this.id = id;
        this.file = file;
        this.client = client;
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
        named.put(path, block);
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
        return recipe(item, count, "", "crafting");
    }

    @Override
    public void smelt(String from, String to) {
        recipe(to, 1, "", "smelting").from(from);
        recipe(to, 1, "_from_blasting", "blasting").from(from);
    }

    @Override
    public void cook(String from, String to) {
        recipe(to, 1, "", "smelting").from(from);
        recipe(to, 1, "_from_smoking", "smoking").from(from);
        recipe(to, 1, "_from_campfire", "campfire_cooking").from(from);
    }

    @Override
    public Recipe cut(String item, int count) {
        return recipe(item, count, "_from_stonecutting", "stonecutting");
    }

    @Override
    public Recipe smith(String item) {
        return recipe(item, 1, "", "smithing_transform");
    }

    @Override
    public Ore ore(String block) {
        onlyWhileLoading("make ores");
        ModOre ore = new ModOre(this, block, (int) ores.stream().filter(one -> one.block.equals(ModRecipe.full(block))).count());
        ores.add(ore);
        return ore;
    }

    @Override
    public Plant plant(String block) {
        onlyWhileLoading("make plants");
        ModPlant plant = new ModPlant(this, block, (int) plants.stream().filter(one -> one.block.equals(ModRecipe.full(block))).count());
        plants.add(plant);
        return plant;
    }

    @Override
    public Menu menu(String title, String... rows) {
        ModMenu menu = new ModMenu(this, title, rows);
        if (!loaded) {
            menus.add(menu);
            open.add(menu::opened);
        }
        return menu;
    }

    @Override
    public Window window(String title) {
        ModWindow window = new ModWindow(this, title);
        if (!loaded) windows.add(window);
        return window;
    }

    Setting setting(String name, ModSetting.Kind kind, Object normal, boolean theirs) {
        onlyWhileLoading("make settings");
        ModSetting setting = new ModSetting(this, name, kind, normal, theirs);
        if (settings.stream().anyMatch(one -> one.name.equals(name))) throw new IllegalArgumentException("there's already a setting called " + name);
        settings.add(setting);
        return setting;
    }

    @Override
    public Setting setting(String name, boolean normal) {
        return setting(name, ModSetting.Kind.YES, normal, false);
    }

    @Override
    public Setting setting(String name, int normal) {
        return setting(name, ModSetting.Kind.NUMBER, normal, false);
    }

    @Override
    public Setting setting(String name, double normal) {
        return setting(name, ModSetting.Kind.DECIMAL, normal, false);
    }

    @Override
    public Setting setting(String name, String normal) {
        return setting(name, ModSetting.Kind.TEXT, normal, false);
    }

    @Override
    public void subtitle(String sound, String text) {
        onlyWhileLoading("use subtitle");
        if (!Noises.own(sound)) throw new IllegalArgumentException("subtitle() is for your own sounds, like \"ding.ogg\", not " + sound);
        Noises.check(this, sound);
        subtitles.put(Noises.clean(sound), ModItem.text("the subtitle of " + sound, text));
    }

    @Override
    public Slots slots(String name, int size) {
        serverOnly("slots");
        return new Held(Saves.box(this, "world", ModItem.given(name, ModMenu.NAMELESS), size), null);
    }

    private ModRecipe recipe(String item, int count, String more, String kind) {
        onlyWhileLoading("make recipes");
        String base = item.substring(item.indexOf(':') + 1) + more;
        String name = base;
        for (int n = 2; taken(name); n++) name = base + "_" + n;
        ModRecipe recipe = new ModRecipe(this, name, item, count, kind);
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
            item.undressed = before.undressed;
            changed(item.path, before.fixed, item.fixed(), later);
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
            item.eat.clear();
            item.hit.clear();
            items.add(item);
            if (file != null) later.add("removed item " + item.path);
        }
        for (ModBlock block : old.blocks) {
            if (blocks.stream().anyMatch(b -> b.path.equals(block.path))) continue;
            block.quiet();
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
        Set<String> all = new TreeSet<>(before.keySet());
        all.addAll(now.keySet());
        for (String what : all) if (!java.util.Objects.equals(before.get(what), now.get(what))) later.add(name + " " + what);
    }

    String hash() {
        StringBuilder all = new StringBuilder();
        for (ModItem item : items) all.append(item.path).append(new TreeMap<>(item.settings())).append(item.use.isEmpty());
        for (ModBlock block : blocks) all.append(block.hash());
        return Integer.toHexString(all.toString().hashCode());
    }

    void onlyWhileLoading(String what) {
        if (loaded) throw new IllegalStateException("can only " + what + " inside load");
    }

    private void serverOnly(String what) {
        if (client) throw new IllegalStateException("game." + what + " only works in server code, send a message instead");
    }

    @Override
    public Client client() {
        screen.used = true;
        return screen;
    }

    @Override
    public void onReceive(String message, Consumer<Message> run) {
        onlyWhileLoading("use onReceive");
        Letter.add(letters, new Letter<>(message, run));
    }

    @Override
    public void onPacket(String name, Consumer<Packet> run) {
        onlyWhileLoading("use onPacket");
        packets.computeIfAbsent(name.startsWith("minecraft:") ? name.substring(10) : name, n -> new CopyOnWriteArrayList<>()).add(run);
    }

    <E> String pack(List<Letter<E>> letters, String name, Object[] values, String where) {
        Letter<E> letter = Letter.find(letters, name);
        if (letter == null) throw new IllegalArgumentException("can't send \"" + name + "\", there's no " + where + " for it in " + id);
        String packed = letter.pack(values);
        if (packed == null) Log.bad(id + ": " + name + " is too long to send", null);
        return packed;
    }

    @Override
    public void send(String message, Object... values) {
        for (Player player : players()) player.send(message, values);
    }

    @Override
    public void onStart(Runnable run) {
        start.add(run);
    }

    @Override
    public void onOpen(Runnable run) {
        open.add(run);
    }

    @Override
    public void onClose(Runnable run) {
        close.add(run);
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
    public void onPlayerClick(Consumer<PlayerClick> run) {
        on(PlayerClick.class, run);
    }

    @Override
    public void onPlayerMove(Consumer<PlayerMove> run) {
        on(PlayerMove.class, run);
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
        if (!client || loaded) clocks.add(clock);
        return clock;
    }

    @Override
    public World world(String name) {
        serverOnly("world");
        return new Land(this, Live.level(name));
    }

    @Override
    public List<Player> players() {
        serverOnly("players");
        List<Player> all = new ArrayList<>();
        for (var player : Live.server().getPlayerList().getPlayers()) if (Events.here(player)) all.add(new Person(this, player));
        return all;
    }

    @Override
    public Player player(String nameOrUuid) {
        serverOnly("player");
        var all = Live.server().getPlayerList();
        var player = nameOrUuid.length() == 36 ? all.getPlayer(uuid(nameOrUuid)) : all.getPlayerByName(nameOrUuid);
        return player == null ? null : new Person(this, player);
    }

    @Override
    public void tell(String text) {
        serverOnly("tell");
        for (Player player : players()) player.tell(text);
    }

    @Override
    public void run(String command) {
        serverOnly("run");
        Live.command(command);
    }

    @Override
    public Data data() {
        serverOnly("data");
        return Saves.of(this, "world");
    }

    private static UUID uuid(String uuid) {
        try {
            return UUID.fromString(uuid);
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("\"" + uuid + "\" isn't a uuid, use player.uuid()");
        }
    }

    @Override
    public Data data(String uuid) {
        serverOnly("data");
        return Saves.of(this, uuid(uuid).toString());
    }

    @Override
    public void log(String text) {
        if (!client || loaded) System.out.println("[" + id + "] " + text);
    }

    boolean off(Level level) {
        return off && (!level.isClientSide() || Live.current() != null);
    }

    private static final int MOST_LOGGED = 5;
    private static final long WINDOW = 60_000_000_000L;
    private static final int MOST_KINDS = 50;
    private long since;
    private final Map<String, Integer> lately = new HashMap<>();
    volatile int broke;

    boolean run(String when, Runnable code) {
        return run(when, code, false);
    }

    boolean run(String when, Runnable code, boolean sent) {
        if (off) return false;
        boolean keep = sent || Side.now.keepsGoing();
        try {
            code.run();
            return true;
        } catch (VirtualMachineError error) {
            if (!(error instanceof StackOverflowError)) throw error;
            failed(when, error, keep);
        } catch (Throwable error) {
            failed(when, error, keep);
        }
        return false;
    }

    private synchronized void failed(String when, Throwable error, boolean keep) {
        long now = System.nanoTime();
        if (broke++ == 0 || now - since > WINDOW) {
            since = now;
            lately.clear();
        }
        if (!keep) off = true;
        if (!keep) Noises.quiet(this);
        Crash.Cause cause = Crash.find(error);
        String kind = (cause == null ? when : cause.place()) + error.getClass().getName();
        if (keep && lately.size() >= MOST_KINDS && !lately.containsKey(kind)) return;
        int times = lately.merge(kind, 1, Integer::sum);
        if (keep && times > MOST_LOGGED) {
            if (times == MOST_LOGGED + 1) Log.bad(id + " keeps breaking " + when + ", the rest of this minute isn't logged", null);
            return;
        }
        String text = id + " broke " + when + (keep ? "" : client ? ", turned its client code off" : ", turned it off");
        Log.bad(text, error);
        text += (cause == null ? "" : "\n  " + cause.place()) + "\n  " + Crash.describe(error);
        if (!keep || times == 1 || !Side.now.keepsGoing()) {
            Errors.add(this, text);
            Side.now.show(text, true);
        }
    }

    synchronized void back() {
        broke = 0;
        lately.clear();
        off = false;
        stopped = false;
        if (half != null) half.back();
        if (file != null) Errors.clear(file);
    }

    void stop() {
        off = true;
        Noises.quiet(this);
        if (half != null) half.stop();
        stopped = true;
    }
}
