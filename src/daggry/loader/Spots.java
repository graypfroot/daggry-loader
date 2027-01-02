package daggry.loader;

import daggry.api.BlockEvent;
import daggry.api.BlockStep;
import daggry.api.BlockUse;
import daggry.api.Living;
import daggry.api.Place;
import daggry.api.PlacedBlock;
import daggry.api.Player;
import daggry.api.World;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;

final class Spots {
    private static final int GRACE = 5, FALL = 2, ALONE = 1 | 2 | 32;
    private static final double LOW = 0.2, NEAR = 4;
    private static final Map<LevelChunk, Spots> all = new WeakHashMap<>();
    private static final Map<LevelChunk, Boolean> started = new WeakHashMap<>();
    private static final Map<ServerLevel, List<Runnable>> later = new WeakHashMap<>();
    private static final Map<Touch, Stay> staying = new HashMap<>();
    private static final Set<Touch> touched = new HashSet<>();

    private final Long2ObjectOpenHashMap<Clock> clocks = new Long2ObjectOpenHashMap<>();
    private final Map<BlockPos, JsonObject> saved = new HashMap<>();
    private final Map<BlockPos, Waiting> waiting = new HashMap<>();
    private final Map<BlockPos, Moving> moving = new HashMap<>();

    private record Clock(Block real, int since) {}

    private record Touch(LivingEntity who, ServerLevel level, BlockPos at) {}

    private record Stay(int since, int last) {}

    private record Moving(BlockState state, Clock clock, int time) {}

    private static final class Waiting {
        boolean last, gone;
        int left;
    }

    private record Due(ModBlock block, BlockPos at, Consumer<BlockEvent> run) {}

    private record Act(PlacedBlock block, Place place, World world) implements BlockEvent {}

    private record Step(PlacedBlock block, Place place, World world, Living living) implements BlockStep {}

    private record Use(PlacedBlock block, Place place, World world, Player player) implements BlockUse {}

    static void clear() {
        synchronized (all) {
            all.clear();
        }
        started.clear();
        later.clear();
        staying.clear();
        touched.clear();
    }

    private static Spots in(LevelChunk chunk, boolean make) {
        synchronized (all) {
            return make ? all.computeIfAbsent(chunk, c -> new Spots()) : all.get(chunk);
        }
    }

    static Place place(Level level, BlockPos at, BlockState state) {
        Place place = Live.place(level, at);
        Body body = Body.of(state);
        if (body == null || !body.front) return place;
        float yaw = state.getValue(BlockStateProperties.HORIZONTAL_FACING).toYRot();
        return new Place(place.world(), place.x(), place.y(), place.z(), yaw > 180 ? yaw - 360 : yaw, 0);
    }

    static boolean signal(ServerLevel level, BlockPos at, BlockState state) {
        if (level.hasNeighborSignal(at)) return true;
        return state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) && level.hasNeighborSignal(Body.upper(state) ? at.below() : at.above());
    }

    static JsonObject saved(ServerLevel level, BlockPos at, Block real, boolean make) {
        LevelChunk chunk = level.getChunkAt(at);
        Spots spots = in(chunk, make);
        ModBlock block = Body.block(chunk.getBlockState(at));
        if (spots == null || block == null || chunk.getBlockState(at).getBlock() != real) return null;
        JsonObject found = spots.saved.get(at);
        if (found != null && found.get("is").getAsString().equals(block.id())) return found;
        if (!make) return null;
        JsonObject made = new JsonObject();
        made.addProperty("is", block.id());
        spots.saved.put(at.immutable(), made);
        return made;
    }

    static void changed(LevelChunk chunk, BlockPos spot, BlockState before, BlockState now, boolean moved) {
        if (before.getBlock() == now.getBlock() || !(chunk.getLevel() instanceof ServerLevel level)) return;
        boolean landing = before.getBlock() == Blocks.MOVING_PISTON;
        Spots pushed = landing ? in(chunk, false) : null;
        Moving carried = pushed == null ? null : pushed.moving.remove(spot);
        boolean lost = carried != null && carried.state.getBlock() != now.getBlock();
        BlockState old = lost ? carried.state : before;
        if (pushed != null && carried == null && Body.of(now) == null) pushed.saved.remove(spot);
        Body gone = Body.of(old), here = Body.of(now);
        if (gone == null && here == null) return;
        BlockPos at = spot.immutable();
        if (gone != null && !Body.upper(old)) {
            Spots spots = in(chunk, false);
            JsonObject had = null;
            if (spots != null) {
                spots.clocks.remove(at.asLong());
                Waiting queued = spots.waiting.remove(at);
                if (queued != null) queued.gone = true;
                had = spots.saved.remove(at);
            }
            if (had != null) Bits.unsaved(chunk);
            ModBlock block = gone.block;
            if (!moved && !block.remove.isEmpty()) {
                JsonObject left = had == null ? new JsonObject() : had;
                later(level, () -> fire(block, "was removed", block.remove, new Act(new Spot(block.mod, level, at, old, left), place(level, at, old), new Land(block.mod, level))));
            }
        }
        if (here != null && !Body.upper(now)) {
            ModBlock block = here.block;
            int time = (int) level.getGameTime();
            boolean goesOn = carried != null && !lost && carried.clock != null;
            if (!block.every.isEmpty()) in(chunk, true).clocks.put(at.asLong(), new Clock(now.getBlock(), goesOn ? carried.clock.since + time - carried.time : time));
            if (!block.power.isEmpty()) {
                boolean lit = !moved && !landing && here.states != null && !Body.state(now).equals(here.states.getPossibleValues().get(0)) && saved(level, at, now.getBlock(), false) == null;
                if (lit) mark(level, at, now.getBlock(), "on", true);
                later(level, () -> {
                    if (lit && !signal(level, at, now)) return;
                    if (lit) mark(level, at, now.getBlock(), "on", false);
                    powered(level, at, now.getBlock());
                });
            }
            if (block.has("falls")) level.scheduleTick(at, now.getBlock(), FALL);
        }
    }

    static void around(BlockState state, Level world, BlockPos spot) {
        ModBlock block = Body.block(state);
        if (!(world instanceof ServerLevel level) || block == null) return;
        if (block.has("falls")) level.scheduleTick(spot.immutable(), state.getBlock(), FALL);
        if (!block.power.isEmpty()) powered(level, Body.upper(state) ? spot.below() : spot.immutable(), state.getBlock());
    }

    private static void mark(ServerLevel level, BlockPos at, Block real, String what, boolean yes) {
        JsonObject saved = saved(level, at, real, yes);
        if (saved == null || saved.has(what) == yes) return;
        if (yes) saved.addProperty(what, true);
        else saved.remove(what);
        Bits.unsaved(level.getChunkAt(at));
    }

    private static void powered(ServerLevel level, BlockPos at, Block real) {
        BlockState state = level.getBlockState(at);
        if (Body.block(state) == null || state.getBlock() != real) return;
        Spots spots = in(level.getChunkAt(at), true);
        Waiting found = spots.waiting.get(at);
        JsonObject saved = saved(level, at, real, false);
        boolean was = found != null ? found.last : saved != null && saved.has("on"), is = signal(level, at, state);
        if (was == is) return;
        Waiting waiting = found == null ? new Waiting() : found;
        spots.waiting.put(at, waiting);
        waiting.last = is;
        waiting.left++;
        later(level, () -> {
            if (--waiting.left == 0) spots.waiting.remove(at, waiting);
            if (!waiting.gone && level.getBlockState(at).getBlock() == real) tell(level, at, real, is);
        });
    }

    private static void tell(ServerLevel level, BlockPos at, Block real, boolean is) {
        BlockState now = level.getBlockState(at);
        ModBlock block = Body.block(now);
        boolean runs = !block.mod.off;
        if (runs) {
            mark(level, at, real, "on", is);
            Spot spot = new Spot(block.mod, level, at, now, null);
            spot.edge = is;
            boolean fine = fire(block, is ? "got power" : "lost power", block.power, new Act(spot, place(level, at, now), new Land(block.mod, level)));
            spot.edge = null;
            mark(level, at, real, "failed", !fine && !block.mod.off);
        }
        if (!block.mod.off) return;
        if (runs) mark(level, at, real, "on", !is);
        mark(level, at, real, "missed", true);
    }

    static void fall(BlockState state, ServerLevel level, BlockPos at) {
        ModBlock block = Body.block(state);
        if (block == null || !block.has("falls") || at.getY() < Bits.bottom(level) || !FallingBlock.isFree(level.getBlockState(at.below()))) return;
        boolean top = state.hasProperty(BlockStateProperties.SLAB_TYPE) && state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.TOP;
        FallingBlockEntity.fall(level, at, top ? state.setValue(BlockStateProperties.SLAB_TYPE, SlabType.BOTTOM) : state);
    }

    static void broke(Level level, BlockPos at, BlockState state) {
        if (state.hasProperty(BlockStateProperties.SLAB_TYPE) && state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE) Block.popResource(level, at, new ItemStack(state.getBlock()));
    }

    static void mining(BlockState state, Level level, BlockPos at, net.minecraft.world.entity.player.Player by) {
        ModBlock block = Body.block(state);
        if (level.isClientSide() || block == null || !block.has("silkTouch") || !Body.upper(state) || by.isCreative() || !by.hasCorrectToolForDrops(state)) return;
        BlockState lower = level.getBlockState(at.below());
        if (lower.getBlock() != state.getBlock() || Body.upper(lower)) return;
        Block.dropResources(lower, level, at.below(), null, by, by.getMainHandItem());
        level.setBlock(at.below(), Blocks.AIR.defaultBlockState(), ALONE);
    }

    static void pushed(Level world, BlockEntity made) {
        if (!(world instanceof ServerLevel level) || !(made instanceof PistonMovingBlockEntity piston) || piston.isSourcePiston() || Body.of(piston.getMovedState()) == null) return;
        BlockPos to = piston.getBlockPos().immutable(), from = to.relative(piston.getMovementDirection().getOpposite());
        LevelChunk before = level.getChunkAt(from), after = level.getChunkAt(to);
        Spots spots = in(before, false);
        in(after, true).moving.put(to, new Moving(piston.getMovedState(), spots == null ? null : spots.clocks.get(from.asLong()), (int) level.getGameTime()));
        JsonObject had = spots == null ? null : spots.saved.remove(from);
        if (had == null) return;
        in(after, true).saved.put(to, had);
        Bits.unsaved(before);
        Bits.unsaved(after);
    }

    static boolean used(BlockState state, Level world, BlockPos at, net.minecraft.world.entity.player.Player by) {
        ModBlock block = Body.block(state);
        if (block == null || block.use.isEmpty() || block.mod.off(world)) return false;
        if (!(world instanceof ServerLevel level)) return true;
        BlockPos base = Body.upper(state) && level.getBlockState(at.below()).getBlock() == state.getBlock() ? at.below() : at;
        fire(block, "was used", block.use, new Use(new Spot(block.mod, level, at, state, null), place(level, base, state), new Land(block.mod, level), new Person(block.mod, by)));
        return true;
    }

    static void touched(BlockState state, Level world, BlockPos spot, Entity by, boolean under) {
        if (!(world instanceof ServerLevel level) || !(by instanceof LivingEntity who) || who.isSpectator()) return;
        Body body = Body.of(state);
        if (body == null || body.block.step.isEmpty()) return;
        boolean inside = Kinds.INSIDE.contains(body.shape) || body.ghost;
        if (under) {
            if (inside) return;
        } else if (!inside) {
            double high = who.getY() - spot.getY();
            if (!Kinds.LOW.contains(body.shape) || !who.onGround() || !(high > 0 && high < LOW) || !who.blockPosition().equals(spot)) return;
        }
        touched.add(new Touch(who, level, Body.upper(state) ? spot.below() : spot.immutable()));
    }

    private static boolean acts(BlockState state) {
        ModBlock block = Body.block(state);
        return block != null && !block.every.isEmpty() && !Body.upper(state);
    }

    static void started(LevelChunk chunk) {
        started(chunk, false);
    }

    private static void started(LevelChunk chunk, boolean again) {
        started.put(chunk, true);
        scan(chunk);
        Spots spots = in(chunk, false);
        if (spots == null || !(chunk.getLevel() instanceof ServerLevel level)) return;
        spots.saved.forEach((at, saved) -> {
            boolean failed = again && saved.has("failed");
            if (failed || saved.has("missed")) later(level, () -> {
                Block real = level.getBlockState(at).getBlock();
                if (failed) mark(level, at, real, "on", !saved.has("on"));
                mark(level, at, real, "failed", false);
                mark(level, at, real, "missed", false);
                powered(level, at, real);
            });
        });
    }

    static void reloaded() {
        for (LevelChunk chunk : List.copyOf(started.keySet())) started(chunk, true);
    }

    private static void scan(LevelChunk chunk) {
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            if (section.hasOnlyAir() || !section.maybeHas(Spots::acts)) continue;
            int x = chunk.getPos().getMinBlockX(), y = SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(i)), z = chunk.getPos().getMinBlockZ();
            for (int n = 0; n < 4096; n++) {
                BlockState state = section.getBlockState(n & 15, n >> 8, n >> 4 & 15);
                if (!acts(state)) continue;
                long at = BlockPos.asLong(x + (n & 15), y + (n >> 8), z + (n >> 4 & 15));
                in(chunk, true).clocks.putIfAbsent(at, new Clock(state.getBlock(), -(int) (at * 0x9E3779B97F4A7C15L >>> 40)));
            }
        }
    }

    private static void later(ServerLevel level, Runnable run) {
        later.computeIfAbsent(level, l -> new ArrayList<>()).add(run);
    }

    static void tick(ServerLevel level) {
        if (!Bits.frozen(level) && !Bits.empty(level)) for (Due due : due(level)) {
            BlockState now = level.getBlockState(due.at);
            if (Body.block(now) != due.block) continue;
            fire(due.block, "did something", List.of(due.run), new Act(new Spot(due.block.mod, level, due.at, now, null), place(level, due.at, now), new Land(due.block.mod, level)));
        }
        steps(level);
        finish(level);
    }

    static void finish(ServerLevel level) {
        List<Runnable> runs = later.remove(level);
        if (runs != null) runs.forEach(Runnable::run);
    }

    private static List<Due> due(ServerLevel level) {
        List<Due> due = new ArrayList<>();
        int time = (int) level.getGameTime();
        synchronized (all) {
            for (var entry : all.entrySet()) {
                LevelChunk chunk = entry.getKey();
                var clocks = entry.getValue().clocks;
                if (clocks.isEmpty() || chunk.getLevel() != level || !chunk.getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING) || !level.shouldTickBlocksAt(chunk.getPos().getWorldPosition())) continue;
                for (var all = clocks.long2ObjectEntrySet().fastIterator(); all.hasNext();) {
                    var next = all.next();
                    Clock clock = next.getValue();
                    ModBlock block = Body.of(clock.real).block;
                    int passed = time - clock.since;
                    if (block.mod.off || passed == 0) continue;
                    for (var beat : block.every) {
                        if (passed % beat.ticks() != 0) continue;
                        BlockPos at = BlockPos.of(next.getLongKey());
                        if (chunk.getBlockState(at).getBlock() != clock.real) {
                            all.remove();
                            break;
                        }
                        due.add(new Due(block, at, beat.run()));
                    }
                }
            }
        }
        return due;
    }

    private static void steps(ServerLevel level) {
        int time = level.getServer().getTickCount();
        for (Touch touch : List.copyOf(touched)) {
            if (touch.level != level) continue;
            touched.remove(touch);
            BlockState state = level.getBlockState(touch.at);
            ModBlock block = Body.block(state);
            if (touch.who.level() != level || !touch.who.isAlive() || block == null || touch.who.distanceToSqr(touch.at.getX() + 0.5, touch.at.getY(), touch.at.getZ() + 0.5) > NEAR * NEAR) continue;
            Stay before = staying.get(touch);
            boolean fresh = before == null || time - before.last > GRACE;
            int since = fresh ? time : before.since;
            staying.put(touch, new Stay(since, time));
            for (var beat : block.step) {
                if (!fresh && (beat.ticks() == 0 || (time - since) / beat.ticks() == (before.last - since) / beat.ticks())) continue;
                fire(block, "was stepped on", List.of(beat.run()), new Step(new Spot(block.mod, level, touch.at, state, null), place(level, touch.at, state), new Land(block.mod, level), Being.of(block.mod, touch.who)));
            }
        }
        staying.values().removeIf(stay -> time - stay.last > GRACE);
    }

    private static <E> boolean fire(ModBlock block, String what, List<Consumer<E>> runs, E event) {
        boolean fine = true;
        for (Consumer<E> run : runs) fine &= block.mod.run("when " + block.id() + " " + what, () -> run.accept(event));
        return fine;
    }

    static byte[] save(LevelChunk chunk) {
        Spots spots = in(chunk, false);
        if (spots == null || spots.saved.isEmpty()) return null;
        JsonObject out = new JsonObject();
        spots.saved.forEach((at, saved) -> {
            BlockState state = chunk.getBlockState(at);
            ModBlock block = Body.block(state);
            if (state.getBlock() == Blocks.MOVING_PISTON || block != null && saved.get("is").getAsString().equals(block.id())) out.add(at.getX() + " " + at.getY() + " " + at.getZ(), saved);
        });
        return out.size() == 0 ? null : out.toString().getBytes(StandardCharsets.UTF_8);
    }

    static void load(LevelChunk chunk, byte[] bytes) {
        if (bytes.length == 0) return;
        try {
            Spots spots = in(chunk, true);
            for (var one : JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject().entrySet()) {
                String[] at = one.getKey().split(" ");
                JsonObject saved = one.getValue().getAsJsonObject();
                saved.get("is").getAsString();
                spots.saved.put(new BlockPos(Integer.parseInt(at[0]), Integer.parseInt(at[1]), Integer.parseInt(at[2])), saved);
            }
        } catch (RuntimeException broken) {
            Log.bad("couldn't read what blocks saved in the chunk at " + chunk.getPos(), broken);
        }
    }
}
