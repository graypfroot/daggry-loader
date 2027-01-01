package daggry.loader;

import daggry.api.Place;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Walk extends Goal {
    private static final Set<String> NEVER = Set.of("minecraft:slime", "minecraft:magma_cube", "minecraft:sulfur_cube", "minecraft:shulker", "minecraft:ghast", "minecraft:phantom", "minecraft:vex", "minecraft:bat", "minecraft:ender_dragon");
    private static final Map<String, Double> NORMAL = Map.of("minecraft:villager", 0.5, "minecraft:wandering_trader", 0.4, "minecraft:iron_golem", 0.6);
    private static final int AGAIN = 10;
    private static final int LOST = 200;
    private static final int TRIES = 3;
    private static final int STRETCH = 32;
    private static final List<Walk> added = new ArrayList<>();

    private final Mob mob;
    private final boolean brain;
    private BlockPos to;
    private BlockPos end;
    private double speed;
    private double closest;
    private double left;
    private Path path;
    private Vec3 at;
    private int node;
    private int idle;
    private int tries;
    private int wait;
    private boolean done = true;

    private Walk(Mob mob) {
        this.mob = mob;
        this.brain = mob.getBrain().checkMemory(MemoryModuleType.WALK_TARGET, MemoryStatus.REGISTERED);
        setFlags(EnumSet.of(Flag.MOVE));
    }

    static boolean start(Mob mob, Place place, double speed) {
        if (!(speed > 0) || speed > 10) throw new IllegalArgumentException("walking speed has to be more than 0 and at most 10, not " + speed);
        BlockPos to = Live.spot(place);
        if (Live.level(place.world()) != mob.level() || mob.isNoAi() || NEVER.contains(Bits.type(mob))) return false;
        if (mob.isPassenger()) mob.stopRiding();
        Walk walk = of(mob);
        if (walk == null) {
            walk = new Walk(mob);
            added.add(walk);
        }
        return walk.go(to, speed);
    }

    private static Walk of(Mob mob) {
        for (Walk walk : added) if (walk.mob == mob) return walk;
        for (WrappedGoal goal : Bits.goals(mob).getAvailableGoals()) if (goal.getGoal() instanceof Walk walk) return walk;
        return null;
    }

    static void addAll() {
        if (added.isEmpty()) return;
        for (Walk walk : added) if (!walk.mob.isRemoved()) Bits.goals(walk.mob).addGoal(-1, walk);
        added.clear();
    }

    static void close() {
        added.clear();
    }

    private boolean go(BlockPos to, double speed) {
        this.to = to;
        this.speed = speed * NORMAL.getOrDefault(Bits.type(mob), 1.0);
        end = null;
        path = null;
        at = mob.position();
        closest = left = Double.MAX_VALUE;
        idle = tries = node = wait = 0;
        done = near(to);
        if (done) {
            mob.getNavigation().stop();
            return true;
        }
        if (!mob.onGround() && Moves.grounded(mob)) mob.setOnGround(true);
        Path found = find();
        if (found == null) {
            done = mob.onGround();
            return !done;
        }
        follow(found);
        if (!mob.level().hasChunkAt(to)) return true;
        return found.canReach() ? found.getTarget().distManhattan(to) <= 1 : Math.sqrt(mob.blockPosition().distSqr(to)) > mob.getAttributeValue(Attributes.FOLLOW_RANGE);
    }

    private boolean near(BlockPos at) {
        return mob.distanceToSqr(at.getX() + 0.5, at.getY(), at.getZ() + 0.5) < 1;
    }

    private BlockPos aim() {
        if (mob.level().hasChunkAt(to)) return to;
        Vec3 from = mob.position(), way = new Vec3(to.getX() + 0.5 - from.x, 0, to.getZ() + 0.5 - from.z).normalize();
        for (int far = STRETCH; far > 0; far -= 8) {
            BlockPos at = BlockPos.containing(from.x + way.x * far, from.y, from.z + way.z * far);
            if (mob.level().hasChunkAt(at)) return mob.level().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at);
        }
        return null;
    }

    private Path find() {
        BlockPos aim = aim();
        return aim == null ? null : mob.getNavigation().createPath(aim, 0);
    }

    private void follow(Path found) {
        end = found.canReach() && mob.level().hasChunkAt(to) ? found.getTarget() : null;
        if (!found.canReach() && mob.getNavigation().isDone()) {
            double now = Math.sqrt(mob.blockPosition().distSqr(to));
            tries = now < left - 1 ? 0 : tries + 1;
            left = Math.min(left, now);
        }
        if (!brain || found != mob.getNavigation().getPath()) mob.getNavigation().moveTo(found, speed);
        else mob.getNavigation().setSpeedModifier(speed);
        if (brain) BehaviorUtils.setWalkAndLookTargetMemories(mob, found.getTarget(), (float) speed, 0);
        wait = AGAIN;
    }

    private void watch() {
        idle++;
        double now = mob.distanceToSqr(to.getX() + 0.5, to.getY(), to.getZ() + 0.5);
        Path current = mob.getNavigation().getPath();
        boolean step = current != null && current == path && current.getNextNodeIndex() > node && !mob.isPassenger() && mob.position().distanceToSqr(at) > 0.25;
        if (now < closest - 1 || step) {
            idle = 0;
            at = mob.position();
        }
        closest = Math.min(closest, now);
        path = current;
        node = current == null ? 0 : current.getNextNodeIndex();
    }

    @Override
    public boolean canUse() {
        return !done;
    }

    @Override
    public boolean canContinueToUse() {
        return !done;
    }

    @Override
    public boolean isInterruptable() {
        return false;
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void start() {
        wait = 0;
    }

    @Override
    public void tick() {
        watch();
        if (near(to) || end != null && near(end) || idle > LOST || tries > TRIES) {
            done = true;
            mob.getNavigation().stop();
            return;
        }
        if (--wait > 0 || !brain && !mob.getNavigation().isDone()) return;
        Path found = find();
        if (found != null) follow(found);
    }
}
