package daggry.loader;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

final class Growing {
    private static final int ORES = 7, NETHER_ORES = 8, PLANTS = 10, SPREAD = 8, TRIES = 4, STEP = 3, FLOORS = 6, CLIENTS = 2, FAR = 8;
    private static final int[] FEATURES = {6, 7, 9};
    private static final Set<String> WORLDS = Set.of("minecraft:overworld", "minecraft:the_nether", "minecraft:the_end");
    private static volatile Plan plan;
    private static volatile boolean failed;
    private static Set<LoadedMod> told = Set.of();

    private record Plan(MinecraftServer server, List<Growth> ores, List<Growth> plants) {}

    private record Near(WorldGenLevel level, ChunkGenerator generator, int x, int z, List<BoundingBox> taken) {
        boolean taken(BlockPos at, int reach) {
            for (BoundingBox box : taken) if (box.inflatedBy(reach).isInside(at)) return true;
            return false;
        }
    }

    private interface Put {
        void run(Near near, RandomSource random, Predicate<BlockPos> fits);
    }

    private record Part(double count, Put put) {}

    private static final class Growth {
        final String id;
        final int salt;
        final List<Part> parts = new ArrayList<>();
        final Set<String> worlds = new HashSet<>();
        final List<Predicate<Holder<Biome>>> biomes = new ArrayList<>();
        volatile boolean broken;

        Growth(LoadedMod mod, String id, int number) {
            this.id = id;
            this.salt = (mod.id + " " + id).hashCode() * 31 + number * 101;
        }
    }

    static void step(ChunkGenerator generator, WorldGenLevel level, ChunkAccess chunk, int step) {
        if (step != PLANTS && step != (level.dimensionType().hasCeiling() ? NETHER_ORES : ORES)) return;
        try {
            Plan now = plan(level.getLevel().getServer());
            List<Growth> all = step == PLANTS ? now.plants : now.ores;
            if (all.isEmpty() || bare(generator)) return;
            String world = Bits.name(level.getLevel());
            Near near = new Near(level, generator, chunk.getPos().getMinBlockX(), chunk.getPos().getMinBlockZ(), taken(level, chunk));
            WorldgenRandom random = new WorldgenRandom(new XoroshiroRandomSource(0));
            long seed = random.setDecorationSeed(level.getSeed(), near.x, near.z);
            for (Growth one : all) {
                boolean everywhere = one.worlds.contains(world);
                if (one.broken || !everywhere && one.biomes.isEmpty()) continue;
                try {
                    for (int i = 0; i < one.parts.size(); i++) {
                        Part part = one.parts.get(i);
                        random.setFeatureSeed(seed, one.salt + i, step);
                        for (int left = (int) (part.count + random.nextDouble()); left > 0; left--) part.put.run(near, new XoroshiroRandomSource(random.nextLong()), at -> everywhere || in(one, level, at));
                    }
                } catch (Throwable error) {
                    if (!one.broken) Log.bad("couldn't put " + one.id + " into the world, it's left out until the mod loads again", error);
                    one.broken = true;
                }
            }
        } catch (Throwable error) {
            if (!failed) Log.bad("couldn't put ores and plants into new chunks", error);
            failed = true;
        }
    }

    private static boolean in(Growth one, WorldGenLevel level, BlockPos at) {
        Holder<Biome> biome = level.getBiome(at);
        for (Predicate<Holder<Biome>> where : one.biomes) if (where.test(biome)) return true;
        return false;
    }

    private static boolean bare(ChunkGenerator generator) {
        if (!(generator instanceof FlatLevelSource flat)) return false;
        var features = generator.getBiomeGenerationSettings(flat.settings().getBiome()).features();
        for (int step : FEATURES) if (features.size() > step && features.get(step).size() > 0) return false;
        return true;
    }

    private static List<BoundingBox> taken(WorldGenLevel level, ChunkAccess chunk) {
        int x = chunk.getPos().getMinBlockX() >> 4, z = chunk.getPos().getMinBlockZ() >> 4;
        Set<StructureStart> starts = new LinkedHashSet<>();
        List<BoundingBox> all = new ArrayList<>();
        for (int nextX = x - 1; nextX <= x + 1; nextX++) for (int nextZ = z - 1; nextZ <= z + 1; nextZ++) {
            ChunkAccess next = level.getChunk(nextX, nextZ);
            if (next != chunk && (next.isUpgrading() || next.isLightCorrect())) all.add(new BoundingBox(nextX * 16, ModOre.LOW, nextZ * 16, nextX * 16 + 15, ModOre.HIGH, nextZ * 16 + 15));
            next.getAllReferences().forEach((structure, from) -> {
                if (structure.step() == GenerationStep.Decoration.UNDERGROUND_STRUCTURES) return;
                for (long at : from.toLongArray()) {
                    int fromX = ChunkPos.getX(at), fromZ = ChunkPos.getZ(at);
                    StructureStart start = Math.abs(fromX - x) > FAR || Math.abs(fromZ - z) > FAR ? null : level.getChunk(fromX, fromZ).getStartForStructure(structure);
                    if (start != null) starts.add(start);
                }
            });
        }
        for (StructureStart start : starts) for (StructurePiece piece : start.getPieces())
            if (piece.getBoundingBox().intersects((x - 1) * 16, (z - 1) * 16, (x + 2) * 16, (z + 2) * 16)) all.add(piece.getBoundingBox());
        return all;
    }

    private static void vein(ModOre.Vein vein, Object ore, Near near, RandomSource random, Predicate<BlockPos> fits) {
        if (vein.high() < near.level.dimensionType().minY()) return;
        BlockPos at = new BlockPos(near.x + random.nextInt(16), height(vein, near.level, random), near.z + random.nextInt(16));
        if (near.taken(at, vein.size() / 8 + vein.size() / 16 + 2) || !fits.test(at)) return;
        if (vein.loose()) {
            for (int i = 0, all = random.nextInt(vein.size() + 1); i < all; i++) Veins.single(ore, near.level, random, at.offset(aside(random, i), aside(random, i), aside(random, i)));
        } else if (vein.size() == 0) Veins.single(ore, near.level, random, at);
        else Veins.vein(ore, near.level, near.generator, random, at);
    }

    private static int aside(RandomSource random, int most) {
        return Math.round((random.nextFloat() - random.nextFloat()) * most);
    }

    private static int height(ModOre.Vein vein, WorldGenLevel level, RandomSource random) {
        int low = Math.max(vein.low(), level.dimensionType().minY()), high = vein.high();
        if (vein.most() == Integer.MIN_VALUE) return low + random.nextInt(high - low + 1);
        double wide = high - low, most = Math.max(0, Math.min(wide, vein.most() - low)), at = random.nextDouble();
        return (int) Math.round(low + (at * wide < most ? Math.sqrt(at * wide * most) : wide - Math.sqrt((1 - at) * wide * (wide - most))));
    }

    private static void patch(ModPlant from, BlockState state, Near near, RandomSource random, Predicate<BlockPos> fits) {
        WorldGenLevel level = near.level;
        var kind = level.dimensionType();
        int x = near.x + random.nextInt(16), z = near.z + random.nextInt(16), bottom = kind.minY() + 1, top = kind.minY() + kind.logicalHeight() - 3;
        int low = from.low == null ? bottom : Math.max(bottom, from.low), high = from.high == null ? top : Math.min(top, from.high);
        if (low > high) return;
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        int floor = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (from.low != null || kind.hasCeiling()) {
            boolean found = false;
            for (int tries = FLOORS; tries > 0 && !found; tries--) {
                at.set(x, low + random.nextInt(high - low + 1), z);
                found = down(level, at, low) && stands(state, level, at);
            }
            if (!found) return;
            floor = at.getY();
        }
        for (int left = from.size, tries = left * TRIES; left > 0 && tries > 0; tries--) {
            at.set(x + random.nextInt(SPREAD) - random.nextInt(SPREAD), Math.min(high, floor + STEP), z + random.nextInt(SPREAD) - random.nextInt(SPREAD));
            if (!down(level, at, Math.max(low, floor - STEP)) || !stands(state, level, at) || near.taken(at, 1) || !fits.test(at)) continue;
            if (state.getBlock() instanceof DoublePlantBlock) DoublePlantBlock.placeAt(level, state, at.immutable(), CLIENTS);
            else level.setBlock(at.immutable(), state, CLIENTS);
            left--;
        }
    }

    private static boolean down(WorldGenLevel level, BlockPos.MutableBlockPos at, int low) {
        boolean air = level.getBlockState(at).isAir();
        while (at.getY() >= low) {
            boolean next = level.getBlockState(at.move(Direction.DOWN)).isAir();
            if (air && !next) {
                at.move(Direction.UP);
                return true;
            }
            air = next;
        }
        return false;
    }

    private static boolean stands(BlockState state, WorldGenLevel level, BlockPos at) {
        BlockPos below = at.below(), above = at.above();
        BlockState ground = level.getBlockState(below);
        if (!level.ensureCanWrite(at) || ground.getBlock() == state.getBlock()) return false;
        if (state.getBlock() instanceof DoublePlantBlock && (!level.ensureCanWrite(above) || !level.getBlockState(above).isAir())) return false;
        if (Block.isShapeFullBlock(state.getShape(level, at)) && !ground.isFaceSturdy(level, below, Direction.UP)) return false;
        return state.canSurvive(level, at);
    }

    static UniformInt xp(ModBlock block, BlockState state) {
        int[] range = block.get("xp");
        return range == null || Body.upper(state) || state.getBlock() instanceof CropBlock crop && !crop.isMaxAge(state) ? null : UniformInt.of(range[0], range[1]);
    }

    static synchronized void changed() {
        plan = null;
        failed = false;
        if (Live.current() == null) told = Set.of();
        else plan(Live.current());
    }

    static Plan plan(MinecraftServer server) {
        Plan now = plan;
        if (now != null && now.server == server) return now;
        synchronized (Growing.class) {
            if (plan == null || plan.server != server) plan = make(server);
            return plan;
        }
    }

    private static Plan make(MinecraftServer server) {
        Plan made = new Plan(server, new ArrayList<>(), new ArrayList<>());
        for (LoadedMod mod : Mods.all) try {
            for (ModOre ore : mod.ores) ore(made, mod, ore);
            for (ModPlant plant : mod.plants) plant(made, mod, plant);
        } catch (RuntimeException error) {
            Log.bad("couldn't get the ores and plants of " + mod.id + " ready", error);
        }
        told = Set.copyOf(Mods.all);
        return made;
    }

    private static void ore(Plan made, LoadedMod mod, ModOre ore) {
        if (!exists(mod, ore.line, ore.block)) return;
        BlockState normal = Bits.block(ore.block).defaultBlockState(), deep = ore.deep == null || !exists(mod, ore.line, ore.deep) ? normal : Bits.block(ore.deep).defaultBlockState();
        for (BlockState state : List.of(normal, deep)) if (state.hasBlockEntity()) {
            tell(mod, ore.line, plain(Bits.id(state.getBlock())) + " can't be an ore, use a block that doesn't keep anything in it");
            return;
        }
        List<String> replaces = ore.replaces.stream().filter(block -> block.startsWith("#") ? group(mod, ore.line, block) : exists(mod, ore.line, block)).toList();
        if (replaces.isEmpty() && !ore.replaces.isEmpty()) return;
        Growth one = new Growth(mod, ore.block, ore.number);
        for (ModOre.Vein vein : ore.veins()) {
            Object shape = Veins.ore(normal, deep, ore.nether(), replaces, vein.size(), vein.air());
            one.parts.add(new Part(vein.count(), (near, random, fits) -> vein(vein, shape, near, random, fits)));
        }
        where(one, made.server, mod, ore.line, ore.in(), "replaces");
        made.ores.add(one);
    }

    private static void plant(Plan made, LoadedMod mod, ModPlant plant) {
        if (!exists(mod, plant.line, plant.block)) return;
        BlockState state = Bits.block(plant.block).defaultBlockState();
        Growth one = new Growth(mod, plant.block, plant.number);
        one.parts.add(new Part(plant.count, (near, random, fits) -> patch(plant, state, near, random, fits)));
        where(one, made.server, mod, plant.line, plant.in(), "growsOn");
        made.plants.add(one);
    }

    private static boolean exists(LoadedMod mod, StackTraceElement[] line, String block) {
        if (Bits.exists("block", block)) return true;
        if (!block.startsWith(mod.id + ":")) tell(mod, line, "no block called " + plain(block));
        return false;
    }

    private static boolean group(LoadedMod mod, StackTraceElement[] line, String group) {
        if (Veins.blocks(group)) return true;
        tell(mod, line, "no group of blocks called " + plain(group));
        return false;
    }

    private static void where(Growth one, MinecraftServer server, LoadedMod mod, StackTraceElement[] line, List<String> in, String blocks) {
        for (String name : in) {
            if (WORLDS.contains(name) || Veins.world(server, name)) {
                one.worlds.add(name);
                continue;
            }
            boolean group = name.startsWith("#");
            Predicate<Holder<Biome>> biome = Veins.biome(server, name);
            if (biome != null) one.biomes.add(biome);
            else tell(mod, line, "no " + (group ? "group of biomes" : "biome or world") + " called " + plain(name) + " for " + plain(one.id) + ((group ? Veins.blocks(name) : Bits.exists("block", name)) ? ", for blocks use " + blocks + "(\"" + plain(name) + "\")" : ""));
        }
    }

    private static String plain(String name) {
        return name.replace("minecraft:", "");
    }

    private static void tell(LoadedMod mod, StackTraceElement[] line, String text) {
        if (told.contains(mod)) return;
        String file = mod.file.getFileName().toString(), at = "";
        for (int i = line.length - 1; i >= 0; i--) if (file.equals(line[i].getFileName())) at = " line " + line[i].getLineNumber();
        Log.bad(file + at + ": " + text, null);
    }
}
