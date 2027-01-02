package daggry.loader;

import daggry.api.Living;
import daggry.api.Look;
import daggry.api.Mob;
import daggry.api.Place;
import daggry.api.PlacedBlock;
import daggry.api.Player;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

final class Sight {
    private static final double FARTHEST = 128;
    private static final double MOVED = 6;
    private static final BlockHitResult END = BlockHitResult.miss(Vec3.ZERO, net.minecraft.core.Direction.UP, BlockPos.ZERO);

    private record Seen(Place place, Place hit, PlacedBlock block, Living living) implements Look {
        @Override
        public Mob mob() {
            return living instanceof Mob mob ? mob : null;
        }

        @Override
        public Player player() {
            return living instanceof Player player ? player : null;
        }
    }

    static Look look(LoadedMod mod, ServerLevel level, Entity self, Vec3 from, Vec3 way, double distance) {
        if (!(distance >= 0)) throw new IllegalArgumentException("can't look " + distance + " blocks far");
        Vec3 to = from.add(way.scale(Math.min(distance, FARTHEST)));
        BlockHitResult wall = BlockGetter.traverseBlocks(from, to, level, (world, at) -> {
            if (!world.hasChunkAt(at)) return END;
            BlockState state = world.getBlockState(at);
            return state.isAir() ? null : world.clipWithInteractionOverride(from, to, at.immutable(), state.getShape(world, at, CollisionContext.empty()), state);
        }, world -> END);
        boolean blocked = wall.getType() == HitResult.Type.BLOCK;
        Vec3 end = blocked ? wall.getLocation() : to;
        ServerPlayer viewer = self instanceof ServerPlayer player ? player : null;
        Entity found = null;
        double best = from.distanceToSqr(end);
        for (Entity one : level.getEntities(self, new AABB(from, end).inflate(MOVED), e -> e instanceof LivingEntity && e.isAlive() && !e.isSpectator() && (e.isPickable() || e instanceof EnderDragon))) {
            if (self != null && one.getRootVehicle() == self.getRootVehicle() || viewer != null && Track.hidden(one, viewer)) continue;
            AABB box = viewer == null ? one.getBoundingBox() : Track.seen(viewer, one);
            if (self == null && box.contains(from)) continue;
            Vec3 hit = box.contains(from) ? from : box.clip(from, end).orElse(null);
            if (hit == null || from.distanceToSqr(hit) > best) continue;
            best = from.distanceToSqr(hit);
            found = one;
            end = hit;
        }
        Place hit = new Place(Bits.name(level), end.x, end.y, end.z);
        PlacedBlock nothing = new Spot(mod, level, BlockPos.containing(end), Blocks.AIR.defaultBlockState(), null);
        if (found != null) return new Seen(Being.place(found), hit, nothing, Being.of(mod, found));
        if (!blocked) return new Seen(hit, hit, nothing, null);
        BlockPos at = wall.getBlockPos();
        return new Seen(Spots.place(level, at, level.getBlockState(at)), hit, Spot.at(mod, level, at), null);
    }
}
