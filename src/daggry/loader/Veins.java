package daggry.loader;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.BlockReplacement;
import net.minecraft.world.level.levelgen.feature.OreFeature;
import net.minecraft.world.level.levelgen.structure.templatesystem.BlockMatchTest;
import net.minecraft.world.level.levelgen.structure.templatesystem.HeightMatchTest;
import net.minecraft.world.level.levelgen.structure.templatesystem.RuleTest;
import net.minecraft.world.level.levelgen.structure.templatesystem.TagMatchTest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

final class Veins {
    private static final int TUFF = 4, CLIENTS = 2;

    private static RuleTest rule(String block) {
        return block.startsWith("#") ? new TagMatchTest(TagKey.create(Registries.BLOCK, Bits.key(block.substring(1)))) : new BlockMatchTest(Bits.block(block));
    }

    static Object ore(BlockState normal, BlockState deep, String nether, List<String> replaces, int size, float air) {
        List<BlockReplacement> all = new ArrayList<>();
        for (String block : replaces) all.add(new BlockReplacement(rule(block), normal));
        if (replaces.isEmpty()) {
            RuleTest tuff = rule("#height_specific_ore_replaceables");
            all.add(new BlockReplacement(rule("#stone_ore_replaceables"), normal));
            all.add(new BlockReplacement(rule("#deepslate_ore_replaceables"), deep));
            all.add(new BlockReplacement(RuleTest.allOf(HeightMatchTest.min(TUFF), tuff), normal));
            all.add(new BlockReplacement(tuff, deep));
            all.add(new BlockReplacement(rule(nether), normal));
            all.add(new BlockReplacement(rule("end_stone"), normal));
        }
        return new OreFeature(List.copyOf(all), size, air);
    }

    static void vein(Object ore, WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos at) {
        ((OreFeature) ore).place(level, generator, random, at);
    }

    static void single(Object ore, WorldGenLevel level, RandomSource random, BlockPos at) {
        if (!level.ensureCanWrite(at)) return;
        BlockState there = level.getBlockState(at);
        for (BlockReplacement one : ((OreFeature) ore).targetStates()) {
            if (!one.target().test(there, at, random) || !((OreFeature) ore).checkAirExposure(level::getBlockState, random, at.mutable())) continue;
            level.setBlock(at, one.state(), CLIENTS);
            return;
        }
    }

    static boolean blocks(String group) {
        Identifier key = Bits.key(group.substring(1));
        return key != null && BuiltInRegistries.BLOCK.get(TagKey.create(Registries.BLOCK, key)).isPresent();
    }

    static boolean world(MinecraftServer server, String id) {
        Identifier key = Bits.key(id);
        return key != null && server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM).containsKey(key);
    }

    static Predicate<Holder<Biome>> biome(MinecraftServer server, String id) {
        boolean group = id.startsWith("#");
        Identifier key = Bits.key(group ? id.substring(1) : id);
        if (key == null) return null;
        var all = server.registryAccess().lookupOrThrow(Registries.BIOME);
        if (group) {
            TagKey<Biome> tag = TagKey.create(Registries.BIOME, key);
            return all.get(tag).isPresent() ? biome -> biome.is(tag) : null;
        }
        ResourceKey<Biome> one = ResourceKey.create(Registries.BIOME, key);
        return all.containsKey(one) ? biome -> biome.is(one) : null;
    }
}
