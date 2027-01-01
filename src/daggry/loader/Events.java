package daggry.loader;

import daggry.api.Block;
import daggry.api.BlockBreak;
import daggry.api.BlockClick;
import daggry.api.BlockPlace;
import daggry.api.Chat;
import daggry.api.Mob;
import daggry.api.MobClick;
import daggry.api.MobDeath;
import daggry.api.MobHit;
import daggry.api.MobKill;
import daggry.api.Place;
import daggry.api.Player;
import daggry.api.PlayerDeath;
import daggry.api.PlayerHurt;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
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
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.Function;

public final class Events {
    private static final Set<Entity> dead = Collections.newSetFromMap(new WeakHashMap<>());
    private static boolean hurting;
    private static ServerPlayer stopped;
    private static int stoppedAt;
    private static final List<Resend> resends = new ArrayList<>();

    private static final class State {
        double damage;
        boolean cancelled;
    }

    private static <E> void fire(Class<E> type, String when, Function<LoadedMod, E> make) {
        for (LoadedMod mod : Mods.all) {
            List<Consumer<E>> runs = mod.listeners(type);
            if (mod.off || runs.isEmpty()) continue;
            E event = make.apply(mod);
            for (Consumer<E> run : runs) mod.run(when, () -> run.accept(event));
        }
    }

    private static Mob mob(LoadedMod mod, Entity entity) {
        return entity instanceof LivingEntity && !(entity instanceof net.minecraft.world.entity.player.Player) ? new Beast(mod, entity) : null;
    }

    private record PlayerEvent(Player player) implements daggry.api.PlayerEvent {}

    public static void joined(ServerPlayer player) {
        for (LoadedMod mod : Mods.all) for (var run : mod.join) mod.run("when a player joined", () -> run.accept(new PlayerEvent(new Person(mod, player))));
    }

    public static void left(ServerPlayer player) {
        for (LoadedMod mod : Mods.all) for (var run : mod.leave) mod.run("when a player left", () -> run.accept(new PlayerEvent(new Person(mod, player))));
    }

    public static void respawned(ServerPlayer player) {
        for (LoadedMod mod : Mods.all) for (var run : mod.respawn) mod.run("when a player respawned", () -> run.accept(new PlayerEvent(new Person(mod, player))));
    }

    public static void tick() {
        for (Resend again : List.copyOf(resends)) {
            if (--again.ticks > 0) continue;
            resends.remove(again);
            again.send();
        }
        Live.tick();
    }

    static void close() {
        resends.clear();
        dead.clear();
        stopped = null;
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

    private record Died(Player player, Mob mob, String cause) implements PlayerDeath {}

    public static void died(LivingEntity entity, DamageSource from) {
        if (entity.level().isClientSide()) return;
        String cause = from.getMsgId();
        if (entity instanceof ServerPlayer player) {
            fire(PlayerDeath.class, "when a player died", mod -> new Died(new Person(mod, player), mob(mod, from.getEntity()), cause));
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

    private record Hurt(Player player, Mob mob, String cause, State state) implements PlayerHurt {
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
        if (hurting || entity.level().isClientSide() || entity.isDeadOrDying() || from.is(DamageTypes.GENERIC_KILL) || harmless(entity, from, damage)) return damage;
        State state = new State();
        state.damage = damage;
        hurting = true;
        try {
            if (entity instanceof ServerPlayer player) {
                if (player.getAbilities().invulnerable) return damage;
                fire(PlayerHurt.class, "when a player got hurt", mod -> new Hurt(new Person(mod, player), mob(mod, from.getEntity()), from.getMsgId(), state));
            } else if (from.getEntity() instanceof ServerPlayer player) {
                fire(MobHit.class, "when " + Bits.type(entity) + " was hit", mod -> new Hit(new Beast(mod, entity), new Person(mod, player), state));
            }
        } finally {
            hurting = false;
        }
        return state.cancelled ? -1 : (float) state.damage;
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

    private record Placed(Block block, Player player, Place place) implements BlockPlace {}

    public static void placed(net.minecraft.world.level.block.Block block, Level level, BlockPos at, LivingEntity by) {
        if (!(by instanceof ServerPlayer player)) return;
        String id = Bits.id(block);
        fire(BlockPlace.class, "when " + id + " was placed", mod -> new Placed(() -> id, new Person(mod, player), Live.place(level, at)));
    }

    private record Click(Block block, Player player, Place place, State state) implements BlockClick {
        @Override
        public void cancel() {
            state.cancelled = true;
        }
    }

    public static boolean clicked(ServerPlayer player, Level level, InteractionHand hand, BlockHitResult hit) {
        if (hand == InteractionHand.MAIN_HAND) {
            BlockPos at = hit.getBlockPos();
            String id = Bits.id(level.getBlockState(at).getBlock());
            State state = new State();
            fire(BlockClick.class, "when " + id + " was clicked", mod -> new Click(() -> id, new Person(mod, player), Live.place(level, at), state));
            stop(player, state);
        }
        if (!stopped(player)) return false;
        player.connection.send(new ClientboundBlockUpdatePacket(level, hit.getBlockPos()));
        player.connection.send(new ClientboundBlockUpdatePacket(level, hit.getBlockPos().relative(hit.getDirection())));
        player.containerMenu.sendAllDataToRemote();
        return true;
    }

    public static boolean used(ServerPlayer player) {
        if (!stopped(player)) return false;
        player.containerMenu.sendAllDataToRemote();
        return true;
    }

    private static void stop(ServerPlayer player, State state) {
        stopped = state.cancelled ? player : null;
        stoppedAt = player.tickCount;
    }

    private static boolean stopped(ServerPlayer player) {
        return stopped == player && player.tickCount - stoppedAt <= 1;
    }

    private record Touch(Mob mob, Player player, State state) implements MobClick {
        @Override
        public void cancel() {
            state.cancelled = true;
        }
    }

    public static boolean touched(net.minecraft.world.entity.player.Player by, Entity entity, InteractionHand hand) {
        if (!(by instanceof ServerPlayer player)) return false;
        if (hand == InteractionHand.MAIN_HAND) {
            State state = new State();
            if (entity instanceof LivingEntity && !(entity instanceof ServerPlayer))
                fire(MobClick.class, "when " + Bits.type(entity) + " was clicked", mod -> new Touch(new Beast(mod, entity), new Person(mod, player), state));
            stop(player, state);
        }
        if (!stopped(player)) return false;
        player.containerMenu.sendAllDataToRemote();
        if (entity instanceof net.minecraft.world.entity.Mob && !entity.isRemoved() && !entity.hasPassenger(player)) {
            var chunks = ((ServerLevel) entity.level()).getChunkSource();
            chunks.removeEntity(entity);
            chunks.addEntity(entity);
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

    private record Break(Level level, BlockPos at, Block block, Player player, State state) implements BlockBreak {
        @Override
        public Place place() {
            return Live.place(level, at);
        }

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
        String id = Bits.id(block);
        State state = new State();
        fire(BlockBreak.class, "when " + id + " was mined", mod -> new Break(level, at, () -> id, new Person(mod, by), state));
        if (state.cancelled) {
            ServerPlayer player = (ServerPlayer) by;
            player.connection.send(new ClientboundBlockUpdatePacket(level, at));
            if (level.getBlockEntity(at) != null) resends.add(new Resend(player, level, at));
        } else if (by.level() != level) {
            finish((ServerLevel) level, at, (ServerPlayer) by);
            return true;
        }
        return state.cancelled;
    }
}
