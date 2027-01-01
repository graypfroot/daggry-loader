package daggry.loader;

import net.minecraft.core.BlockPos;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLongArray;

public final class Track {
    static final int KEPT = 32;
    private static final int SENT = 512;
    private static final long TICK = 50_000_000;
    private static final long SMOOTHED = 3 * TICK;
    private static final long OLDEST = 10 * TICK;
    private static final int SWEEP = 100;
    private static final double JUMP = 5;
    private static final double SLACK = 1;
    private static final int MARK = 0x5D000000;
    private static final int MARKED = 0xFF000000;
    private static final AABB NOWHERE = new AABB(0, 1e9, 0, 0, 1e9, 0);

    static final class Trail {
        private final AABB[] boxes = new AABB[KEPT];
        private ServerLevel level;
        int last = -2;
        int count;

        AABB at(int tick) {
            return tick <= last && tick > last - count ? boxes[Math.floorMod(tick, KEPT)] : null;
        }
    }

    private static final class Link {
        final AtomicLongArray sent = new AtomicLongArray(SENT);
        volatile double ping = -1;
        int seen = -1;
    }

    static final class Hide {
        boolean all;
        final Set<UUID> from = new HashSet<>();
        final Set<UUID> to = new HashSet<>();
        WeakReference<Entity> who;

        boolean from(UUID viewer) {
            return from.contains(viewer) || all && !to.contains(viewer);
        }
    }

    private static final long[] times = new long[KEPT];
    private static int last = -1;
    private static final Map<Entity, Trail> trails = new IdentityHashMap<>();
    private static final Map<UUID, Link> links = new ConcurrentHashMap<>();
    private static final Field ENTITIES;
    private static Method update;
    private static Field watchers;
    private static boolean hiding;
    private static Entity blink;
    private static ServerPlayer blinking;

    static {
        ENTITIES = field(net.minecraft.server.level.ChunkMap.class, Int2ObjectMap.class);
    }

    private static Field field(Class<?> owner, Class<?> type) {
        for (Field field : owner.getDeclaredFields()) {
            if (field.getType() != type) continue;
            field.setAccessible(true);
            return field;
        }
        throw new IllegalStateException("no " + type.getSimpleName() + " in " + owner);
    }

    public static void record(ServerLevel level) {
        MinecraftServer server = Live.current();
        if (server == null || level.players().isEmpty()) return;
        int now = server.getTickCount();
        if (last != now) times[Math.floorMod(now, KEPT)] = System.nanoTime();
        last = now;
        for (Entity entity : level.getAllEntities()) {
            if (!(entity instanceof LivingEntity)) continue;
            Trail trail = trails.computeIfAbsent(entity, e -> new Trail());
            AABB box = entity.getBoundingBox(), before = trail.at(trail.last);
            if (trail.last == now) continue;
            if (trail.last != now - 1 || trail.level != level || before == null || before.getCenter().distanceToSqr(box.getCenter()) > JUMP * JUMP) trail.count = 0;
            trail.level = level;
            trail.last = now;
            trail.boxes[Math.floorMod(now, KEPT)] = box;
            trail.count = Math.min(KEPT, trail.count + 1);
        }
        if (now % SWEEP == 0) trails.values().removeIf(trail -> trail.last < now - SWEEP);
        if (now % 2 == 0) for (ServerPlayer player : level.players()) ping(player, now);
    }

    private static void ping(ServerPlayer player, int now) {
        if (Hello.home(player.getUUID()) || !Events.here(player)) return;
        Link link = links.computeIfAbsent(player.getUUID(), id -> new Link());
        link.sent.set(Math.floorMod(now, SENT), System.nanoTime());
        player.connection.send(Wire.ping(MARK | now & ~MARKED));
        if (now % 20 == 0 && Hello.friend(player.getUUID())) player.connection.send(Wire.down("ping/" + ping(player)));
    }

    static boolean ours(int id) {
        return (id & MARKED) == MARK;
    }

    public static boolean pong(PacketListener listener, Packet<?> packet, int id) {
        if (!(listener instanceof ServerGamePacketListenerImpl from) || !ours(id)) return false;
        MinecraftServer server = Live.current();
        Link link = links.get(from.player.getUUID());
        if (server == null || link == null) return true;
        int now = server.getTickCount(), tick = now - (now - id & ~MARKED);
        if (server.isSameThread()) {
            if (tick > link.seen && now - tick < 20 * 60) link.seen = tick;
            return true;
        }
        long sent = now - tick < SENT ? link.sent.getAndSet(Math.floorMod(tick, SENT), 0) : 0;
        double took = (System.nanoTime() - sent) / 1e6;
        if (sent != 0) link.ping = link.ping < 0 ? took : link.ping + (took - link.ping) * 0.1;
        Packets.swap(from, packet);
        return true;
    }

    static int ping(ServerPlayer player) {
        if (Hello.home(player.getUUID())) return 0;
        Link link = links.get(player.getUUID());
        return link == null || link.ping < 0 ? Bits.latency(player) : (int) Math.round(link.ping);
    }

    private static int behind(ServerPlayer player) {
        Link link = links.get(player.getUUID());
        long now = times[Math.floorMod(last, KEPT)], seen = now - ping(player) * 1_000_000L;
        if (link != null && link.seen >= 0 && last - link.seen < KEPT) seen = Math.max(seen - 2 * TICK, times[Math.floorMod(link.seen, KEPT)]);
        seen = Math.max(seen - SMOOTHED, now - OLDEST) + TICK / 2;
        int back = 0;
        while (back < KEPT - 1 && back < last && times[Math.floorMod(last - back, KEPT)] > seen) back++;
        return back;
    }

    static Trail trail(Entity entity) {
        Trail trail = trails.get(entity);
        return trail != null && trail.level == entity.level() ? trail : null;
    }

    static AABB seen(ServerPlayer player, Entity target) {
        Trail trail = Settings.lagCompensation ? trail(target) : null;
        AABB box = trail == null ? null : trail.at(trail.last - Math.min(behind(player), trail.count - 1));
        return box == null ? target.getBoundingBox() : box;
    }

    public static AABB reach(Entity target, ServerGamePacketListenerImpl from) {
        ServerPlayer player = from.player;
        AABB now = target.getBoundingBox();
        if (hidden(target, player)) return NOWHERE;
        if (!Settings.lagCompensation || !target.isAlive() || Bits.reaches(player, now)) return now;
        Trail trail = trail(target);
        if (trail == null) return now;
        Vec3 eye = player.getEyePosition();
        double most = Bits.reach(player) + SLACK;
        int back = behind(player);
        for (int late = Math.max(0, back - 1); late <= back + 1; late++) {
            AABB old = trail.at(trail.last - late);
            if (old == null || !(old.distanceToSqr(eye) < most * most)) continue;
            Vec3 near = new Vec3(Math.max(old.minX, Math.min(old.maxX, eye.x)), Math.max(old.minY, Math.min(old.maxY, eye.y)), Math.max(old.minZ, Math.min(old.maxZ, eye.z)));
            if (player.level().clip(new ClipContext(eye, near, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.MISS) return old;
        }
        return now;
    }

    static boolean loaded(ServerLevel level, double x, double y, double z) {
        return level.hasChunkAt(BlockPos.containing(x, y, z));
    }

    private static boolean one(Entity entity, UUID viewer) {
        for (LoadedMod mod : Mods.all) {
            Hide hide = mod.hides.get(entity.getUUID());
            if (hide != null && !mod.off && hide.from(viewer)) return true;
        }
        return false;
    }

    public static boolean hidden(Entity entity, ServerPlayer viewer) {
        if (entity == blink && viewer == blinking) return true;
        if (!hiding || entity == viewer || entity.hasIndirectPassenger(viewer)) return false;
        for (Entity at = entity; at != null; at = at.getVehicle()) if (at != viewer && !at.hasIndirectPassenger(viewer) && one(at, viewer.getUUID())) return true;
        return false;
    }

    static void hide(LoadedMod mod, Entity entity, java.util.function.Consumer<Hide> change) {
        UUID id = entity.getUUID();
        Hide hide = mod.hides.computeIfAbsent(id, i -> new Hide());
        hide.who = new WeakReference<>(entity);
        change.accept(hide);
        if (!hide.all && hide.from.isEmpty()) mod.hides.remove(id);
        hiding = Mods.all.stream().anyMatch(m -> !m.hides.isEmpty());
        refresh(entity);
    }

    static void unhide(LoadedMod mod) {
        if (mod.hides.isEmpty()) return;
        Set<UUID> all = Set.copyOf(mod.hides.keySet());
        mod.hides.clear();
        hiding = Mods.all.stream().anyMatch(m -> !m.hides.isEmpty());
        MinecraftServer server = Live.current();
        if (server == null) return;
        for (ServerLevel level : server.getAllLevels()) for (UUID id : all) {
            Entity entity = level.getEntity(id);
            if (entity != null) refresh(entity);
        }
    }

    private static void refresh(Entity entity) {
        ServerLevel level = (ServerLevel) entity.level();
        update(entity, level.players());
        for (Entity rider : entity.getIndirectPassengers()) update(rider, level.players());
        if (entity instanceof ServerPlayer player) for (ServerPlayer viewer : level.getServer().getPlayerList().getPlayers()) if (viewer != player) viewer.connection.send(Bits.listed(player, !one(player, viewer.getUUID())));
    }

    private static Object tracker(Entity entity) {
        try {
            return ((Int2ObjectMap<?>) ENTITIES.get(((ServerLevel) entity.level()).getChunkSource().chunkMap)).get(entity.getId());
        } catch (IllegalAccessException error) {
            throw new IllegalStateException(error);
        }
    }

    private static void update(Entity entity, List<ServerPlayer> viewers) {
        Object tracker = tracker(entity);
        if (tracker == null) return;
        try {
            if (update == null) {
                for (Method method : tracker.getClass().getDeclaredMethods()) if (method.getParameterCount() == 1 && method.getParameterTypes()[0] == List.class) update = method;
                update.setAccessible(true);
            }
            update.invoke(tracker, List.copyOf(viewers));
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException(error);
        }
    }

    static void again(Entity entity, ServerPlayer viewer) {
        blink = entity;
        blinking = viewer;
        try {
            update(entity, List.of(viewer));
        } finally {
            blink = null;
            blinking = null;
        }
        update(entity, List.of(viewer));
    }

    static List<ServerPlayer> watching(Entity entity) {
        Object tracker = tracker(entity);
        List<ServerPlayer> all = new ArrayList<>();
        if (tracker == null) return all;
        try {
            if (watchers == null) watchers = field(tracker.getClass(), Set.class);
            for (Object one : (Set<?>) watchers.get(tracker)) all.add(((ServerPlayerConnection) one).getPlayer());
        } catch (IllegalAccessException error) {
            throw new IllegalStateException(error);
        }
        return all;
    }

    static void joined(ServerPlayer player) {
        if (!hiding) return;
        for (ServerPlayer other : Live.server().getPlayerList().getPlayers()) {
            if (other == player) continue;
            if (one(other, player.getUUID())) player.connection.send(Bits.listed(other, false));
            if (one(player, other.getUUID())) other.connection.send(Bits.listed(player, false));
        }
    }

    static void left(ServerPlayer player) {
        links.remove(player.getUUID());
        trails.remove(player);
        forget(player);
    }

    static void forget(Entity entity) {
        if (!hiding) return;
        for (LoadedMod mod : Mods.all) mod.hides.remove(entity.getUUID());
        hiding = Mods.all.stream().anyMatch(m -> !m.hides.isEmpty());
    }

    private static void find(UUID id, Hide hide) {
        Entity known = hide.who.get();
        if (known != null && (known.getRemovalReason() == null || known.getRemovalReason().shouldDestroy())) return;
        for (ServerLevel level : Live.server().getAllLevels()) {
            Entity entity = level.getEntity(id);
            if (entity != null) hide.who = new WeakReference<>(entity);
        }
    }

    private static boolean dead(Hide hide) {
        Entity entity = hide.who.get();
        return entity != null && !(entity instanceof ServerPlayer) && entity.getRemovalReason() != null && entity.getRemovalReason().shouldDestroy();
    }

    static void tidy() {
        if (!hiding || Live.server().getTickCount() % SWEEP != 0) return;
        for (LoadedMod mod : Mods.all) {
            mod.hides.forEach(Track::find);
            mod.hides.values().removeIf(Track::dead);
        }
        hiding = Mods.all.stream().anyMatch(m -> !m.hides.isEmpty());
    }

    static void close() {
        trails.clear();
        links.clear();
        for (LoadedMod mod : Mods.all) mod.hides.clear();
        hiding = false;
        last = -1;
    }

    public static boolean quiet(PlayerList list, Entity from, double x, double y, double z, double range, Object world, Packet<?> packet) {
        if (!hiding || !(from instanceof ServerPlayer player) || Mods.all.stream().noneMatch(mod -> mod.hides.containsKey(player.getUUID()))) return false;
        for (ServerPlayer to : List.copyOf(list.getPlayers())) {
            if (to == player || to.level().dimension() != world || hidden(player, to)) continue;
            if (to.distanceToSqr(x, y, z) < range * range) to.connection.send(packet);
        }
        return true;
    }
}
