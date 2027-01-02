package daggry.loader;

import daggry.api.BlockBreak;
import daggry.api.BlockClick;
import daggry.api.BlockPlace;
import daggry.api.Chat;
import daggry.api.ItemHit;
import daggry.api.Living;
import daggry.api.Mob;
import daggry.api.MobClick;
import daggry.api.MobDeath;
import daggry.api.MobHit;
import daggry.api.MobKill;
import daggry.api.Place;
import daggry.api.PlacedBlock;
import daggry.api.Player;
import daggry.api.PlayerClick;
import daggry.api.PlayerDeath;
import daggry.api.PlayerHurt;
import daggry.api.PlayerMove;
import daggry.api.World;

import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.Function;

public final class Events {
    private static final Set<Entity> dead = Collections.newSetFromMap(new WeakHashMap<>());
    private static final List<Runnable> later = new ArrayList<>();
    private static final int BROKEN = 2001;
    private static final float STOPPED = -1;
    private static final int AGAIN = 20;
    private static boolean hurting;
    private static boolean byCode;
    private static boolean dug;
    private static boolean landed;
    private static LoadedMod miner;
    private static Level breakingIn;
    private static BlockPos breaking;
    private static final int SAME_CLICK = 3;
    private static final Map<UUID, Click> clicks = new HashMap<>();
    private static final Set<UUID> here = new HashSet<>();
    private static final List<Resend> resends = new ArrayList<>();

    private record Click(int tick, Object at, boolean cancelled) {}

    private static final class State {
        double damage;
        boolean cancelled;
        boolean struck;
        int safe;
        float last;
    }

    private static <E> void fire(Class<E> type, String when, Function<LoadedMod, E> make) {
        for (LoadedMod mod : Mods.all) {
            List<Consumer<E>> runs = mod.listeners(type);
            if (mod.off || runs.isEmpty() || mod == miner && type == BlockBreak.class) continue;
            E event = make.apply(mod);
            for (Consumer<E> run : runs) mod.run(when, () -> run.accept(event));
        }
    }

    private static Mob mob(LoadedMod mod, Entity entity) {
        return entity instanceof LivingEntity && !(entity instanceof net.minecraft.world.entity.player.Player) ? new Beast(mod, entity) : null;
    }

    private static Player by(LoadedMod mod, ServerPlayer hurt, DamageSource from) {
        return from.getEntity() instanceof ServerPlayer other && other != hurt ? new Person(mod, other) : null;
    }

    private record PlayerEvent(Player player) implements daggry.api.PlayerEvent {}

    static boolean here(ServerPlayer player) {
        return here.contains(player.getUUID());
    }

    private static void each(String when, Function<LoadedMod, List<Runnable>> of) {
        for (LoadedMod mod : Mods.all) for (Runnable run : of.apply(mod)) mod.run(when, run);
    }

    public static void opened() {
        Packets.refresh();
        each("when the world opened", mod -> mod.open);
    }

    public static void joined(Connection connection, ServerPlayer player) {
        here.add(player.getUUID());
        if (here.size() > 1) Live.shared = true;
        Hello.joined(connection, player);
        Track.joined(player);
        for (LoadedMod mod : Mods.all) for (var run : mod.join) mod.run("when a player joined", () -> run.accept(new PlayerEvent(new Person(mod, player))));
    }

    static void later(Runnable run) {
        later.add(run);
    }

    private static void runLater() {
        List<Runnable> now = List.copyOf(later);
        later.clear();
        now.forEach(Runnable::run);
    }

    public static void left(ServerPlayer player) {
        if (!here(player)) return;
        leave(player);
        Saves.left();
    }

    private static void leave(ServerPlayer player) {
        runLater();
        here.remove(player.getUUID());
        for (LoadedMod mod : Mods.all) for (var run : mod.leave) mod.run("when a player left", () -> run.accept(new PlayerEvent(new Person(mod, player))));
        clicks.remove(player.getUUID());
        spots.remove(player.getUUID());
        Hello.left(player);
        Inbox.left(player);
        Shown.left(player);
        Track.left(player);
        Moves.forget(player);
    }

    static void stopping(MinecraftServer server) {
        if (Live.current() == null) return;
        try {
            for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) if (here(player)) leave(player);
            for (ServerLevel level : server.getAllLevels()) Spots.finish(level);
            each("when the world closed", mod -> mod.close);
            for (int again = 0; again < AGAIN; again++) for (ServerLevel level : server.getAllLevels()) Spots.finish(level);
        } catch (Throwable error) {
            Log.bad("something went wrong while closing the world", error);
        }
        Opened.close(null);
        Saves.save();
    }

    public static void respawned(ServerPlayer player) {
        settle(player);
        Moves.forget(player);
        for (LoadedMod mod : Mods.all) for (var run : mod.respawn) mod.run("when a player respawned", () -> run.accept(new PlayerEvent(new Person(mod, player))));
    }

    public static void tick() {
        runLater();
        for (Resend again : List.copyOf(resends)) {
            if (--again.ticks > 0) continue;
            resends.remove(again);
            again.send();
        }
        Live.shared = here.size() > 1;
        Walk.addAll();
        Track.tidy();
        Moves.tick();
        moves();
        Live.tick();
        Shown.tick();
    }

    private static final Map<UUID, Place> spots = new HashMap<>();

    static void settle(Entity moved) {
        spots.remove(moved.getUUID());
    }

    private record Move(Player player, Place from, Place to, State state) implements PlayerMove {
        @Override
        public void cancel() {
            state.cancelled = true;
        }
    }

    private static boolean same(Place a, Place b) {
        return a.x() == b.x() && a.y() == b.y() && a.z() == b.z() && a.world().equals(b.world());
    }

    private static void moves() {
        if (Mods.all.stream().allMatch(mod -> mod.off || mod.listeners(PlayerMove.class).isEmpty())) {
            spots.clear();
            return;
        }
        for (ServerPlayer player : List.copyOf(Live.server().getPlayerList().getPlayers())) {
            if (!here(player) || player.isDeadOrDying()) continue;
            Place to = Being.place(player), from = spots.put(player.getUUID(), to);
            if (from == null || same(from, to)) continue;
            State state = new State();
            fire(PlayerMove.class, "when a player moved", mod -> new Move(new Person(mod, player), from, to, state));
            if (player.hasDisconnected() || !state.cancelled || !same(to, Being.place(player))) continue;
            ServerLevel back = Bits.level(Live.server(), from.world());
            if (back == null) continue;
            Moves.forget(player);
            Bits.notFlying(player);
            Bits.teleport(player, back, from.x(), from.y(), from.z(), player.getYRot(), player.getXRot());
            player.resetFallDistance();
            spots.put(player.getUUID(), Being.place(player));
        }
    }

    static void close() {
        later.clear();
        resends.clear();
        dead.clear();
        clicks.clear();
        here.clear();
        spots.clear();
        Spots.clear();
        Track.close();
        Moves.close();
        Walk.close();
    }

    private static final class Resend {
        private final ServerPlayer player;
        private final Level level;
        private final BlockPos at;
        private int ticks = 2;

        Resend(ServerPlayer player, Level level, BlockPos at) {
            this.player = player;
            this.level = level;
            this.at = at;
        }

        void send() {
            BlockEntity inside = player.level() == level && !player.hasDisconnected() ? level.getBlockEntity(at) : null;
            var packet = inside == null ? null : inside.getUpdatePacket();
            if (packet != null) player.connection.send(packet);
        }
    }

    private static void drop(Entity from, String item, int count) {
        new Land(null, (ServerLevel) from.level()).drop(new Place(Bits.name(from.level()), from.getX(), from.getY() + 0.5, from.getZ()), item, count);
    }

    private record Death(Mob mob, String cause, Entity real) implements MobDeath {
        @Override
        public void drop(String item, int count) {
            Events.drop(real, item, count);
        }
    }

    private record Kill(Mob mob, Player player, String cause, Entity real) implements MobKill {
        @Override
        public void drop(String item, int count) {
            Events.drop(real, item, count);
        }
    }

    private record Died(Player player, Mob mob, Player by, String cause) implements PlayerDeath {}

    public static void died(LivingEntity entity, DamageSource from) {
        if (entity.level().isClientSide()) return;
        String cause = from.getMsgId();
        if (entity instanceof ServerPlayer player) {
            fire(PlayerDeath.class, "when a player died", mod -> new Died(new Person(mod, player), mob(mod, from.getEntity()), by(mod, player, from), cause));
            return;
        }
        if (entity.isRemoved() || !dead.add(entity)) return;
        fire(MobDeath.class, "when " + Bits.type(entity) + " died", mod -> new Death(new Beast(mod, entity), cause, entity));
        if (killer(entity, from) instanceof ServerPlayer killer)
            fire(MobKill.class, "when " + Bits.type(entity) + " was killed", mod -> new Kill(new Beast(mod, entity), new Person(mod, killer), cause, entity));
    }

    private static Entity killer(LivingEntity entity, DamageSource from) {
        return from.getEntity() != null || from.is(DamageTypes.GENERIC_KILL) ? from.getEntity() : entity.getKillCredit();
    }

    private record Hit(Mob mob, Player player, State state) implements MobHit {
        @Override
        public double damage() {
            return state.damage;
        }

        @Override
        public void damage(double damage) {
            set(state, damage);
        }

        @Override
        public void cancel() {
            state.cancelled = true;
        }
    }

    private record Hurt(Player player, Mob mob, Player by, String cause, State state) implements PlayerHurt {
        @Override
        public double damage() {
            return state.damage;
        }

        @Override
        public void damage(double damage) {
            set(state, damage);
        }

        @Override
        public void cancel() {
            state.cancelled = true;
        }
    }

    private record Strike(Player player, Living target, State state) implements ItemHit {
        @Override
        public double damage() {
            return state.damage;
        }

        @Override
        public void damage(double damage) {
            set(state, damage);
        }

        @Override
        public void cancel() {
            state.cancelled = true;
        }
    }

    private static void strike(LivingEntity target, DamageSource from, State state) {
        if (byCode || !(from.getEntity() instanceof ServerPlayer player) || player == target) return;
        ModItem item = Items.of(Bits.weapon(from));
        if (item == null || item.hit.isEmpty()) return;
        int safe = Bits.safe(target);
        float last = Bits.lastHurt(target);
        ItemHit event = new Strike(new Person(item.mod, player), Being.of(item.mod, target), state);
        byCode(() -> {
            for (var run : item.hit) item.mod.run("when " + item.id() + " hit " + Bits.type(target), () -> run.accept(event));
        });
        state.safe = Bits.safe(target);
        state.last = Bits.lastHurt(target);
        state.struck = state.safe != safe || state.last != last;
        Bits.safe(target, safe, last);
    }

    static void byCode(Runnable hurt) {
        boolean before = byCode;
        byCode = true;
        try {
            hurt.run();
        } finally {
            byCode = before;
        }
    }

    private static void set(State state, double damage) {
        if (!(damage >= 0)) throw new IllegalArgumentException("damage can't be " + damage);
        state.damage = damage;
    }

    private static boolean harmless(LivingEntity entity, DamageSource from, float damage) {
        if (from.is(DamageTypeTags.IS_FIRE) && entity.hasEffect(MobEffects.FIRE_RESISTANCE)) return true;
        if (Bits.safe(entity) > 10 && !from.is(DamageTypeTags.BYPASSES_COOLDOWN) && damage <= Bits.lastHurt(entity)) return true;
        return Bits.immune(entity, from);
    }

    public static float hurt(LivingEntity entity, DamageSource from, float damage) {
        if (entity.level().isClientSide()) return damage;
        landed = false;
        if (hurting || entity.isDeadOrDying() || from.is(DamageTypes.GENERIC_KILL) || harmless(entity, from, damage)) return damage;
        if (entity instanceof ServerPlayer player && player.getAbilities().invulnerable) return damage;
        State state = new State();
        state.damage = damage;
        strike(entity, from, state);
        if (entity.isDeadOrDying()) {
            landed = !state.cancelled;
            return STOPPED;
        }
        hurting = true;
        try {
            if (entity instanceof ServerPlayer player) {
                fire(PlayerHurt.class, "when a player got hurt", mod -> new Hurt(new Person(mod, player), mob(mod, from.getEntity()), by(mod, player, from), from.getMsgId(), state));
            } else if (from.getEntity() instanceof ServerPlayer player) {
                fire(MobHit.class, "when " + Bits.type(entity) + " was hit", mod -> new Hit(new Beast(mod, entity), new Person(mod, player), state));
            }
        } finally {
            hurting = false;
        }
        boolean nothing = state.cancelled || state.damage == 0;
        if (state.struck && nothing) Bits.safe(entity, state.safe, state.last);
        landed = state.struck && nothing && !state.cancelled;
        return state.cancelled || landed ? STOPPED : (float) state.damage;
    }

    public static boolean landed() {
        boolean was = landed;
        landed = false;
        return was;
    }

    private record Said(Player player, String text, State state) implements Chat {
        @Override
        public void cancel() {
            state.cancelled = true;
        }
    }

    public static boolean said(ServerPlayer player, String text) {
        State state = new State();
        fire(Chat.class, "when a player said something", mod -> new Said(new Person(mod, player), text, state));
        return state.cancelled;
    }

    private record Placed(PlacedBlock block, Player player, Place place, World world) implements BlockPlace {}

    public static void placed(net.minecraft.world.level.block.Block block, Level level, BlockPos at, LivingEntity by) {
        if (!(by instanceof ServerPlayer player)) return;
        ServerLevel world = (ServerLevel) level;
        BlockState state = level.getBlockState(at);
        Function<LoadedMod, BlockPlace> make = mod -> new Placed(new Spot(mod, world, at, state, null), new Person(mod, player), Spots.place(level, at, state), new Land(mod, world));
        String when = "when " + Bits.id(block) + " was placed";
        ModBlock ours = Body.block(block.defaultBlockState());
        if (ours != null && !ours.place.isEmpty()) {
            BlockPlace event = make.apply(ours.mod);
            for (var run : ours.place) ours.mod.run(when, () -> run.accept(event));
        }
        fire(BlockPlace.class, when, make);
    }

    private record BlockTouch(PlacedBlock block, Player player, Place place, World world, State state) implements BlockClick {
        @Override
        public void cancel() {
            state.cancelled = true;
        }
    }

    private static Click recent(ServerPlayer player, Object at) {
        Click click = clicks.get(player.getUUID());
        return click != null && Live.server().getTickCount() - click.tick <= SAME_CLICK && (at == null || at.equals(click.at)) ? click : null;
    }

    private static Click remember(ServerPlayer player, Object at, State state) {
        Click click = new Click(Live.server().getTickCount(), at, state.cancelled);
        clicks.put(player.getUUID(), click);
        return click;
    }

    private static Click click(ServerPlayer player, Level level, BlockPos at) {
        ServerLevel world = (ServerLevel) level;
        BlockState block = level.getBlockState(at);
        State state = new State();
        fire(BlockClick.class, "when " + Bits.id(block.getBlock()) + " was clicked", mod -> new BlockTouch(new Spot(mod, world, at, block, null), new Person(mod, player), Spots.place(level, at, block), new Land(mod, world), state));
        return remember(player, at, state);
    }

    public static boolean clicked(ServerPlayer player, Level level, InteractionHand hand, BlockHitResult hit) {
        BlockPos at = hit.getBlockPos().immutable();
        Click click = hand == InteractionHand.MAIN_HAND ? null : recent(player, at);
        if (click == null) click = click(player, level, at);
        if (!click.cancelled) return false;
        player.connection.send(new ClientboundBlockUpdatePacket(level, at));
        player.connection.send(new ClientboundBlockUpdatePacket(level, at.relative(hit.getDirection())));
        player.containerMenu.sendAllDataToRemote();
        return true;
    }

    public static boolean used(ServerPlayer player, ItemStack stack) {
        Click click = recent(player, null);
        if (click == null || !click.cancelled) {
            ClipContext.Fluid fluid = Bits.aims(stack);
            if (fluid == null) return false;
            Vec3 eye = player.getEyePosition(), end = eye.add(player.getLookAngle().scale(Bits.blockReach(player)));
            BlockHitResult hit = player.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, fluid, player));
            if (hit.getType() != HitResult.Type.BLOCK || click != null && hit.getBlockPos().equals(click.at)) return false;
            if (!click(player, player.level(), hit.getBlockPos().immutable()).cancelled) return false;
        }
        player.containerMenu.sendAllDataToRemote();
        return true;
    }

    private record Touch(Mob mob, Player player, State state) implements MobClick {
        @Override
        public void cancel() {
            state.cancelled = true;
        }
    }

    private record Meet(Player player, Player other, State state) implements PlayerClick {
        @Override
        public void cancel() {
            state.cancelled = true;
        }
    }

    public static boolean touched(net.minecraft.world.entity.player.Player by, Entity entity, InteractionHand hand) {
        if (!(by instanceof ServerPlayer player) || !(entity instanceof LivingEntity)) return false;
        Click click = hand == InteractionHand.MAIN_HAND ? null : recent(player, entity.getUUID());
        if (click == null) {
            State state = new State();
            if (entity instanceof ServerPlayer other) fire(PlayerClick.class, "when a player was clicked", mod -> new Meet(new Person(mod, player), new Person(mod, other), state));
            else fire(MobClick.class, "when " + Bits.type(entity) + " was clicked", mod -> new Touch(new Beast(mod, entity), new Person(mod, player), state));
            click = remember(player, entity.getUUID(), state);
        }
        if (!click.cancelled) return false;
        player.containerMenu.sendAllDataToRemote();
        if (entity instanceof net.minecraft.world.entity.Mob && !entity.isRemoved() && !entity.hasPassenger(player)) {
            Track.again(entity, player);
        }
        return true;
    }

    private static void finish(ServerLevel level, BlockPos at, ServerPlayer player) {
        BlockState state = level.getBlockState(at);
        if (state.isAir()) return;
        BlockEntity inside = level.getBlockEntity(at);
        var block = state.getBlock();
        block.playerWillDestroy(level, at, state, player);
        if (!level.removeBlock(at, false)) return;
        block.destroy(level, at, state);
        if (player.isCreative()) return;
        ItemStack tool = player.getMainHandItem(), before = tool.copy();
        boolean right = player.hasCorrectToolForDrops(state);
        tool.mineBlock(level, state, at, player);
        if (right) block.playerDestroy(level, player, at, state, inside, before);
    }

    static boolean mine(LoadedMod mod, ServerPlayer player, BlockPos at) {
        ServerLevel level = (ServerLevel) player.level();
        if (miner != null || level == breakingIn && at.equals(breaking)) return false;
        BlockState state = level.getBlockState(at);
        if (state.isAir() || state.getBlock() instanceof LiquidBlock || !level.mayInteract(player, at)) return false;
        if (!player.isCreative() && state.getDestroySpeed(level, at) < 0) return false;
        miner = mod;
        try {
            if (!player.gameMode.destroyBlock(at)) return false;
        } finally {
            miner = null;
        }
        dug = true;
        player.connection.send(new ClientboundLevelEventPacket(BROKEN, at, net.minecraft.world.level.block.Block.getId(state), false));
        return true;
    }

    private record Break(Level level, BlockPos at, PlacedBlock block, Player player, Place place, World world, State state) implements BlockBreak {
        @Override
        public void cancel() {
            state.cancelled = true;
        }

        @Override
        public void drop(String item, int count) {
            Items.each(item, count, stack -> net.minecraft.world.level.block.Block.popResource(level, at, stack));
        }
    }

    public static boolean mined(net.minecraft.world.level.block.Block block, Level level, BlockPos pos, net.minecraft.world.entity.player.Player by) {
        BlockPos at = pos.immutable();
        ServerLevel world = (ServerLevel) level;
        BlockState was = level.getBlockState(at);
        State state = new State();
        Level before = breakingIn;
        BlockPos last = breaking;
        boolean other = dug;
        breakingIn = level;
        breaking = at;
        dug = false;
        try {
            fire(BlockBreak.class, "when " + Bits.id(block) + " was mined", mod -> new Break(level, at, new Spot(mod, world, at, was, null), new Person(mod, by), Spots.place(level, at, was), new Land(mod, world), state));
        } finally {
            breakingIn = before;
            breaking = last;
        }
        BlockState now = level.getBlockState(at);
        boolean gone = dug && (now.isAir() || now.getBlock() instanceof LiquidBlock);
        dug = other;
        if (state.cancelled) {
            ServerPlayer player = (ServerPlayer) by;
            player.connection.send(new ClientboundBlockUpdatePacket(level, at));
            if (level.getBlockEntity(at) != null) resends.add(new Resend(player, level, at));
        } else if (by.level() != level) {
            finish((ServerLevel) level, at, (ServerPlayer) by);
            return true;
        }
        return state.cancelled || gone;
    }
}
