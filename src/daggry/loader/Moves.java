package daggry.loader;

import daggry.api.Place;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class Moves {
    private static final double TINY = 1e-7;
    private static final double FARTHEST = 32;
    private static final int LONGEST = 100;
    private static final int SMOOTH = 4;
    private static final Field WAITING = waiting();
    private static final double ELSEWHERE = 5;
    private static final Map<UUID, Step> pending = new HashMap<>();

    private record Step(ServerLevel level, Vec3 at, Vec3 by) {}

    private static Field waiting() {
        for (Field field : ServerGamePacketListenerImpl.class.getDeclaredFields()) {
            if (field.getType() != Vec3.class || Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            return field;
        }
        throw new IllegalStateException("couldn't find out how minecraft waits for teleports");
    }

    static boolean waiting(ServerPlayer player) {
        try {
            return WAITING.get(player.connection) != null;
        } catch (IllegalAccessException error) {
            throw new IllegalStateException(error);
        }
    }

    private static Vec3 collide(Entity entity, Vec3 step, AABB box) {
        return Entity.collideBoundingBox(entity, step, box, entity.level(), List.of());
    }

    static boolean move(Entity entity, Vec3 step) {
        if (step.length() > FARTHEST) throw new IllegalArgumentException("move can go " + (int) FARTHEST + " blocks at most, use teleport");
        if (entity.isPassenger()) entity.stopRiding();
        if (entity instanceof ServerPlayer player && player.isSleeping()) player.stopSleepInBed(true, true);
        else if (entity instanceof LivingEntity living && living.isSleeping()) living.stopSleeping();
        if (!(entity instanceof ServerPlayer player)) {
            Vec3 free = collide(entity, step, entity.getBoundingBox());
            entity.setPos(entity.getX() + free.x, entity.getY() + free.y, entity.getZ() + free.z);
            entity.resetFallDistance();
            return free.distanceToSqr(step) < TINY;
        }
        Step waiting = pending.get(player.getUUID());
        Vec3 before = waiting == null || elsewhere(waiting, player) ? Vec3.ZERO : waiting.by;
        Vec3 free = collide(player, step, player.getBoundingBox().move(before.x, before.y, before.z));
        pending.put(player.getUUID(), new Step((ServerLevel) player.level(), player.position(), before.add(free)));
        flush(player);
        return free.distanceToSqr(step) < TINY;
    }

    private static boolean elsewhere(Step step, ServerPlayer player) {
        return step.level != player.level() || step.at.distanceToSqr(player.position()) > ELSEWHERE * ELSEWHERE;
    }

    private static void flush(ServerPlayer player) {
        if (waiting(player)) return;
        Step step = pending.remove(player.getUUID());
        if (step == null || step.by.lengthSqr() == 0 || player.isDeadOrDying() || elsewhere(step, player)) return;
        Vec3 free = collide(player, step.by, player.getBoundingBox());
        Bits.notFlying(player);
        player.teleportRelative(free.x, free.y, free.z);
        player.resetFallDistance();
        Events.settle(player);
    }

    static void tick() {
        if (pending.isEmpty()) return;
        for (UUID id : List.copyOf(pending.keySet())) {
            ServerPlayer player = Live.server().getPlayerList().getPlayer(id);
            if (player == null) pending.remove(id);
            else flush(player);
        }
    }

    static void forget(Entity entity) {
        pending.remove(entity.getUUID());
    }

    static void close() {
        pending.clear();
    }

    static Vec3 velocity(Entity entity) {
        Entity moving = entity.getRootVehicle();
        Track.Trail trail = Track.trail(entity);
        int back = trail == null ? 0 : Math.min(SMOOTH, trail.count - 1);
        if (back < 1) return entity instanceof ServerPlayer ? Vec3.ZERO : moving.getDeltaMovement();
        return feet(trail.at(trail.last)).subtract(feet(trail.at(trail.last - back))).scale(1.0 / back);
    }

    private static Vec3 feet(AABB box) {
        return new Vec3((box.minX + box.maxX) / 2, box.minY, (box.minZ + box.maxZ) / 2);
    }

    static boolean grounded(Entity entity) {
        AABB box = entity.getBoundingBox();
        return collide(entity, new Vec3(0, -0.05, 0), box).y > -0.05;
    }

    static boolean fits(Entity entity, Place place) {
        ServerLevel level = Live.level(place.world());
        Live.spot(place);
        double half = entity.getBbWidth() / 2;
        AABB box = new AABB(place.x() - half, place.y(), place.z() - half, place.x() + half, place.y() + entity.getBbHeight(), place.z() + half).deflate(TINY);
        for (int x = Mth.floor(box.minX) >> 4; x <= Mth.floor(box.maxX) >> 4; x++) for (int z = Mth.floor(box.minZ) >> 4; z <= Mth.floor(box.maxZ) >> 4; z++) level.getChunk(x, z);
        return level.noCollision((Entity) null, box);
    }

    private static double rise(Track.Trail trail, int back) {
        return trail.at(trail.last - back).minY - trail.at(trail.last - back - 1).minY;
    }

    private static boolean flying(Entity entity) {
        if (entity.isNoGravity() || entity instanceof LivingEntity living && living.isFallFlying()) return true;
        if (entity instanceof ServerPlayer player) return player.getAbilities().flying;
        Track.Trail trail = Track.trail(entity);
        if (trail == null || trail.count <= SMOOTH) return false;
        for (int i = 0; i < SMOOTH; i++) if (Math.abs(rise(trail, i)) > 0.003) return false;
        return true;
    }

    private static Vec3 start(Entity entity) {
        Vec3 speed = velocity(entity);
        Track.Trail trail = Track.trail(entity);
        double rise = trail == null || trail.count < 2 ? 0 : rise(trail, 0);
        return rise == 0 ? speed : new Vec3(speed.x, rise, speed.z);
    }

    static Place predict(Entity entity, double seconds) {
        if (!(seconds >= 0)) throw new IllegalArgumentException("can't predict " + seconds + " seconds");
        ServerLevel level = (ServerLevel) entity.level();
        Entity moving = entity.getRootVehicle();
        Vec3 speed = start(entity);
        AABB box = moving.getBoundingBox();
        Vec3 start = feet(box);
        boolean ground = grounded(moving), flying = !ground && flying(moving);
        for (int i = 0; i < Math.min(LONGEST, (int) Math.round(seconds * 20)); i++) {
            Vec3 want = flying ? speed : new Vec3(speed.x, (speed.y - 0.08) * 0.98, speed.z), free = collide(moving, want, box);
            boolean climbed = false;
            if (ground && (free.x != want.x || free.z != want.z)) {
                AABB up = box.move(0, moving.maxUpStep(), 0);
                Vec3 over = collide(moving, new Vec3(want.x, 0, want.z), up);
                if (level.noCollision((Entity) null, up.deflate(TINY)) && over.horizontalDistanceSqr() > free.horizontalDistanceSqr() + TINY) {
                    box = up.move(over.x, 0, over.z);
                    free = collide(moving, new Vec3(0, -moving.maxUpStep(), 0), box);
                    climbed = true;
                }
            }
            box = box.move(free.x, free.y, free.z);
            ground = climbed || want.y < 0 && free.y != want.y;
            speed = new Vec3(climbed || free.x == want.x ? speed.x : 0, !climbed && free.y == want.y ? want.y : 0, climbed || free.z == want.z ? speed.z : 0);
            Vec3 at = feet(box);
            if (!Track.loaded(level, at.x, at.y, at.z)) break;
        }
        Vec3 went = feet(box).subtract(start);
        return Being.place(entity).move(went.x, went.y, went.z);
    }
}
