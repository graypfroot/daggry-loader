package daggry.loader;

import daggry.api.BlockEvent;
import daggry.api.BlockStep;
import daggry.api.BlockUse;
import daggry.api.Living;
import daggry.api.Place;
import daggry.api.PlacedBlock;
import daggry.api.Player;
import daggry.api.World;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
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
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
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
import java.util.function.Supplier;

final class Spots {
    private static final int GRACE = 5, FALL = 2, ALONE = 1 | 2 | 32, REACH = 4, LYING = 300, LOOK = 20, AGAIN = 100;
    private static final double LOW = 0.2, NEAR = 4, FAR = 1e7;
    private static final Map<LevelChunk, Spots> all = new WeakHashMap<>();
    private static final Map<LevelChunk, Boolean> started = new WeakHashMap<>();
    private static final Set<LevelChunk> full = Collections.newSetFromMap(new WeakHashMap<>()), crowded = Collections.newSetFromMap(new WeakHashMap<>()), dark = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Map<LevelChunkSection, byte[]> early = new WeakHashMap<>();
    private static final Map<ServerLevel, List<Runnable>> later = new WeakHashMap<>();
    private static final Map<Touch, Stay> staying = new HashMap<>();
    private static final Set<Touch> touched = new HashSet<>();
    private static boolean told;

    private final Long2ObjectOpenHashMap<Clock> clocks = new Long2ObjectOpenHashMap<>();
    private final Map<BlockPos, JsonObject> saved = new HashMap<>();
    private final Map<BlockPos, Inside> boxes = new HashMap<>();
    private final List<Lost> lost = new ArrayList<>();
    private final Map<BlockPos, Waiting> waiting = new HashMap<>();
    private final Map<BlockPos, Moving> moving = new HashMap<>();

    private record Inside(String is, Box box) {}

    private record Lost(BlockPos at, JsonObject saved) {}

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
            early.clear();
        }
        started.clear();
        full.clear();
        crowded.clear();
        dark.clear();
        told = false;
        later.clear();
        staying.clear();
        touched.clear();
    }

    private static Spots in(LevelChunk chunk, boolean make) {
        synchronized (all) {
            byte[] bytes = early.isEmpty() ? null : early.remove(chunk.getSection(0));
            if (bytes != null) load(chunk, bytes);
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
        return make ? spots.make(at.immutable(), block.id()) : null;
    }

    private static JsonObject entry(String is) {
        JsonObject made = new JsonObject();
        made.addProperty("is", is);
        return made;
    }

    private JsonObject make(BlockPos at, String is) {
        JsonObject made = entry(is);
        JsonObject before = saved.put(at, made);
        if (before != null && before.has("slots")) lost.add(new Lost(at, before));
        return made;
    }

    static Box box(ServerLevel level, BlockPos spot) {
        LevelChunk chunk = level.getChunkAt(spot);
        BlockState state = chunk.getBlockState(spot);
        ModBlock block = Body.block(state);
        BlockPos at = Body.upper(state) ? spot.below() : spot.immutable();
        if (block == null || block.inside == null || chunk.getBlockState(at).getBlock() != state.getBlock()) return null;
        Spots spots = in(chunk, true);
        Inside now = spots.boxes.get(at);
        if (now != null && now.box.look == block.inside && now.is.equals(block.id())) return now.box;
        if (now != null) spots.store(at, now, true);
        JsonObject saved = saved(level, at, state.getBlock(), false);
        Box made = new Box(block.inside.slots(), block.inside, saved == null ? null : saved.getAsJsonObject("slots"), () -> {
            Bits.unsaved(level.getChunkAt(at));
            level.updateNeighbourForOutputSignal(at, state.getBlock());
        });
        made.now = () -> level.isLoaded(at) ? box(level, at) : null;
        spots.boxes.put(at, new Inside(block.id(), made));
        if (made.dirty) Bits.unsaved(chunk);
        return made;
    }

    private void store(BlockPos at, Inside full, boolean gone) {
        if (full.box.dirty) {
            JsonObject now = saved.get(at), slots = full.box.save();
            boolean other = now != null && !now.get("is").getAsString().equals(full.is);
            JsonObject to = other ? entry(full.is) : now == null ? make(at, full.is) : now;
            if (slots == null) to.remove("slots");
            else to.add("slots", slots);
            if (!other && to.size() == 1) saved.remove(at);
            if (other && slots != null) lost.add(new Lost(at, to));
        }
        if (!gone) return;
        full.box.close();
        boxes.remove(at);
    }

    static void spill(ServerLevel level, BlockPos at, String is, Box box) {
        spill(level, new Lost(at, entry(is)), box);
        Bits.unsaved(level.getChunkAt(at));
    }

    private static void spill(ServerLevel level, Lost one, Box box) {
        for (ItemStack stack : box.empty()) level.addFreshEntity(item(level, one.at, stack));
        JsonObject rest = box.save();
        if (rest == null) return;
        Box.tell();
        one.saved.add("slots", rest);
        in(level.getChunkAt(one.at), true).lost.add(one);
    }

    private static Box box(Lost one) {
        return new Box(0, null, one.saved.getAsJsonObject("slots"), () -> {});
    }

    private static ItemEntity item(ServerLevel level, BlockPos at, ItemStack stack) {
        return new ItemEntity(level, at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5, stack);
    }

    private static int hang(ServerLevel level, Lost one) {
        Box box = box(one);
        BlockPos at = one.at;
        while (!level.getBlockState(at).getCollisionShape(level, at).isEmpty()) at = at.above();
        List<ItemStack> all = box.empty();
        for (ItemStack stack : all) {
            ItemEntity item = item(level, at, stack);
            item.setDeltaMovement(Vec3.ZERO);
            item.setNoGravity(true);
            item.setUnlimitedLifetime();
            Bits.keep(item);
            level.addFreshEntity(item);
            one.saved.addProperty("fell", item.getUUID().toString());
        }
        level.getChunkSource().getLightEngine().checkBlock(one.at);
        JsonObject rest = box.save();
        if (!all.isEmpty() && rest != null) one.saved.add("rest", rest);
        return all.size();
    }

    private boolean emptied(Lost one) {
        if (one.saved.remove("fell") == null) return false;
        JsonElement rest = one.saved.remove("rest");
        lost.remove(one);
        if (rest == null) return true;
        Box.tell();
        one.saved.add("slots", rest);
        lost.add(one);
        return false;
    }

    private static JsonObject left(JsonObject saved) {
        if (!Bits.exists("block", saved.get("is").getAsString())) saved.addProperty("gone", true);
        return saved;
    }

    private boolean back(ServerLevel level, Lost one) {
        String is = one.saved.get("is").getAsString();
        if (!one.saved.has("gone") || !Bits.exists("block", is) || !level.getBlockState(one.at).isAir()) return false;
        BlockState state = Bits.block(is).defaultBlockState();
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) return false;
        one.saved.remove("gone");
        saved.put(one.at, one.saved);
        if (level.setBlock(one.at, state, 3)) return true;
        saved.remove(one.at);
        return false;
    }

    private boolean drop(ServerLevel level, LevelChunk chunk) {
        int x = chunk.getPos().getMinBlockX(), z = chunk.getPos().getMinBlockZ(), fell = 0, waits = 0;
        int lying = level.getEntitiesOfClass(ItemEntity.class, new AABB(x, -FAR, z, x + 16, FAR, z + 16)).size();
        BlockPos next = null;
        for (Lost one : List.copyOf(lost)) {
            if (one.saved.has("fell") && level.getEntity(UUID.fromString(one.saved.get("fell").getAsString())) != null) {
                Bits.unsaved(chunk);
                if (emptied(one)) continue;
            }
            one.saved.remove("fell");
            one.saved.remove("rest");
            if (back(level, one)) lost.remove(one);
            else if (waits == 0 && (lying + fell == 0 || lying + fell + Box.stacks(one.saved.getAsJsonObject("slots")) <= LYING)) {
                int all = hang(level, one);
                fell += all;
                if (all == 0 && lost.remove(one)) lost.add(one);
            } else if (waits++ == 0) next = one.at;
        }
        if (waits > 0) crowded.add(chunk);
        if (waits > 0 && !told) Log.say("the items of " + waits + " more blocks wait at " + key(next) + ", too much is there already. pick some up, then more comes");
        told |= waits > 0;
        if (fell > 0) Bits.unsaved(chunk);
        return fell > 0;
    }

    private static void drop(ServerLevel level) {
        int time = level.getServer().getTickCount();
        if (time % LOOK != 0) return;
        for (LevelChunk chunk : List.copyOf(dark)) {
            if (chunk.getLevel() != level) continue;
            dark.remove(chunk);
            var light = new ClientboundLightUpdatePacket(chunk.getPos(), level.getLightEngine(), null, null);
            level.getChunkSource().chunkMap.getPlayers(chunk.getPos(), false).forEach(player -> player.connection.send(light));
        }
        if (time % AGAIN == 0) {
            full.addAll(crowded);
            crowded.clear();
        }
        List<LevelChunk> done = new ArrayList<>();
        for (LevelChunk chunk : List.copyOf(full)) {
            if (chunk.getLevel() != level) continue;
            boolean here = chunk.getFullStatus().isOrAfter(FullChunkStatus.FULL);
            if (here && (level.noSave || !Bits.settled(level, chunk))) continue;
            full.remove(chunk);
            if (here && in(chunk, true).drop(level, chunk)) done.add(chunk);
        }
        if (done.isEmpty()) return;
        dark.addAll(done);
        level.getServer().saveEverything(true, true, false);
        for (LevelChunk chunk : done) {
            Spots spots = in(chunk, true);
            List.copyOf(spots.lost).forEach(spots::emptied);
            Bits.unsaved(chunk);
        }
        level.getChunkSource().save(true);
    }

    private static boolean fits(BlockState state, JsonObject saved) {
        ModBlock block = Body.block(state);
        return state.getBlock() == Blocks.MOVING_PISTON || block != null && saved.get("is").getAsString().equals(block.id());
    }

    static void changed(LevelChunk chunk, BlockPos spot, BlockState before, BlockState now, boolean moved) {
        if (before.getBlock() == now.getBlock() || !(chunk.getLevel() instanceof ServerLevel level)) return;
        boolean landing = before.getBlock() == Blocks.MOVING_PISTON;
        Spots pushed = landing ? in(chunk, false) : null;
        Moving carried = pushed == null ? null : pushed.moving.remove(spot);
        boolean lost = carried != null && carried.state.getBlock() != now.getBlock();
        BlockState old = lost ? carried.state : before;
        if (pushed != null && carried == null && Body.of(now) == null && pushed.saved.containsKey(spot)) {
            Lost left = new Lost(spot.immutable(), pushed.saved.remove(spot));
            if (left.saved.has("slots")) spill(level, left, box(left));
        }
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
                Inside full = spots.boxes.get(at);
                if (full != null) spots.store(at, full, true);
                had = spots.saved.remove(at);
            }
            if (had != null) Bits.unsaved(chunk);
            ModBlock block = gone.block;
            Spot was = new Spot(block.mod, level, at, old, had == null ? new JsonObject() : had);
            if (!moved && !block.remove.isEmpty()) later(level, () -> {
                fire(block, "was removed", block.remove, new Act(was, place(level, at, old), new Land(block.mod, level)));
                was.spill();
            });
            else was.spill();
            if (block.inside != null) level.updateNeighbourForOutputSignal(at, old.getBlock());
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
        Inside full = spots == null ? null : spots.boxes.get(from);
        if (full != null) spots.store(from, full, true);
        in(after, true).moving.put(to, new Moving(piston.getMovedState(), spots == null ? null : spots.clocks.get(from.asLong()), (int) level.getGameTime()));
        JsonObject had = spots == null ? null : spots.saved.remove(from);
        if (had == null) return;
        in(after, true).saved.put(to, had);
        Bits.unsaved(before);
        Bits.unsaved(after);
    }

    static boolean used(BlockState state, Level world, BlockPos at, net.minecraft.world.entity.player.Player by) {
        ModBlock block = Body.block(state);
        boolean runs = block != null && !block.use.isEmpty() && !block.mod.off(world);
        if (!runs && (block == null || block.inside == null)) return false;
        if (!(world instanceof ServerLevel level)) return true;
        BlockPos base = Body.upper(state) && level.getBlockState(at.below()).getBlock() == state.getBlock() ? at.below() : at;
        var open = by.containerMenu;
        Object window = Windows.now(by.getUUID());
        if (runs) fire(block, "was used", block.use, new Use(new Spot(block.mod, level, at, state, null), place(level, base, state), new Land(block.mod, level), new Person(block.mod, by)));
        if (block.inside == null || by.containerMenu != open || Windows.now(by.getUUID()) != window) return true;
        Supplier<Box> box = () -> by.level() == level && by.getEyePosition().distanceTo(Vec3.atCenterOf(base)) <= Bits.blockReach((ServerPlayer) by) + REACH ? box(level, base) : null;
        Opened.open((ServerPlayer) by, block.inside, box);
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
        if (!again) for (var one : List.copyOf(spots.saved.entrySet())) {
            if (!one.getValue().has("slots") || fits(chunk.getBlockState(one.getKey()), one.getValue())) continue;
            spots.saved.remove(one.getKey());
            spots.lost.add(new Lost(one.getKey(), left(one.getValue())));
        }
        if (!again && !spots.lost.isEmpty()) full.add(chunk);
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
        drop(level);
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
        if (spots == null) return null;
        List.copyOf(spots.boxes.entrySet()).forEach(full -> spots.store(full.getKey(), full.getValue(), false));
        JsonObject out = new JsonObject();
        for (Lost one : spots.lost) out.add(key(one.at) + " " + out.size(), one.saved);
        spots.saved.forEach((at, saved) -> {
            boolean fits = fits(chunk.getBlockState(at), saved);
            if (fits || saved.has("slots")) out.add(key(at) + (fits ? "" : " " + out.size()), fits ? saved : left(saved));
        });
        return out.size() == 0 ? null : out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String key(BlockPos at) {
        return at.getX() + " " + at.getY() + " " + at.getZ();
    }

    static byte[] early(ChunkAccess chunk) {
        synchronized (all) {
            return early.get(chunk.getSection(0));
        }
    }

    static void load(ChunkAccess made, byte[] bytes) {
        if (bytes.length == 0) return;
        if (!(made instanceof LevelChunk chunk)) {
            synchronized (all) {
                early.put(made.getSection(0), bytes);
            }
            return;
        }
        try {
            Spots spots = in(chunk, true);
            for (var one : JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject().entrySet()) {
                String[] at = one.getKey().split(" ");
                JsonObject saved = one.getValue().getAsJsonObject();
                saved.get("is").getAsString();
                BlockPos spot = new BlockPos(Integer.parseInt(at[0]), Integer.parseInt(at[1]), Integer.parseInt(at[2]));
                if (at.length > 3) spots.lost.add(new Lost(spot, saved));
                else spots.saved.put(spot, saved);
            }
        } catch (RuntimeException broken) {
            Log.bad("couldn't read what blocks saved in the chunk at " + chunk.getPos(), broken);
        }
    }
}
