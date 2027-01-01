package daggry.loader;

import daggry.api.BlockUse;
import daggry.api.Place;
import daggry.api.Player;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.BlockHitResult;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class Blocks {
    static final List<Block> made = new ArrayList<>();

    private static final Map<String, Real> byId = new HashMap<>();

    static void swap(ModBlock block) {
        byId.get(block.id()).block = block;
    }

    static void register() {
        for (LoadedMod mod : Mods.all) {
            for (ModBlock block : mod.blocks) {
                ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(mod.id, block.path));
                block.fixed = block.settings();
                Real real = new Real(block, properties(block).setId(key));
                byId.put(block.id(), real);
                made.add(Registry.register(BuiltInRegistries.BLOCK, key, real));
            }
        }
    }

    private static BlockBehaviour.Properties properties(ModBlock block) {
        BlockBehaviour.Properties to = BlockBehaviour.Properties.of().mapColor(MapColor.STONE).strength(1.5f).sound(BlockSoundSets.STONE);
        if (block.like != null) {
            Block like = BuiltInRegistries.BLOCK.getOptional(Identifier.tryParse(block.like)).orElse(null);
            if (like == null) {
                Log.bad(block.id() + " can't be like " + block.like + ", no block called that", null);
                block.like = null;
            } else {
                copy(like, to);
                if (block.tool == null && like.defaultBlockState().requiresCorrectToolForDrops()) to.requiresCorrectToolForDrops();
            }
        }
        if (block.hardness != null) to.strength(block.hardness);
        if (block.light != null) {
            int light = block.light;
            to.lightLevel(state -> light);
        }
        if (block.level != null) to.requiresCorrectToolForDrops();
        if (block.sound != null) {
            var sound = sound(block.sound);
            if (sound == null) Log.bad(block.id() + ": no sound called " + block.sound, null);
            else to.sound(sound);
        }
        return to;
    }

    private static void copy(Block like, BlockBehaviour.Properties to) {
        BlockState state = like.defaultBlockState();
        int light = state.getLightEmission();
        to.mapColor(like.defaultMapColor()).strength(like.defaultDestroyTime(), like.getExplosionResistance()).lightLevel(s -> light)
            .friction(like.getFriction()).speedFactor(like.getSpeedFactor()).jumpFactor(like.getJumpFactor());
        state.getSounds().ifPresentOrElse(to::sound, to::noSound);
        if (!state.canOcclude()) to.noOcclusion();
        if (state.ignitedByLava()) to.ignitedByLava();
    }

    @SuppressWarnings("unchecked")
    private static ResourceKey<net.minecraft.world.level.block.sounds.BlockSoundSet> sound(String id) {
        try {
            for (Field field : BlockSoundSets.class.getFields()) {
                if (field.get(null) instanceof ResourceKey<?> key && key.identifier().toString().equals(id))
                    return (ResourceKey<net.minecraft.world.level.block.sounds.BlockSoundSet>) key;
            }
        } catch (IllegalAccessException error) {
            Log.bad("couldn't read the block sounds", error);
        }
        return null;
    }

    private static final class Real extends Block {
        private volatile ModBlock block;

        Real(ModBlock block, Properties properties) {
            super(properties);
            this.block = block;
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, net.minecraft.world.entity.player.Player player, BlockHitResult hit) {
            ModBlock block = this.block;
            if (block.use.isEmpty() || block.mod.off(level)) return super.useWithoutItem(state, level, pos, player, hit);
            if (!level.isClientSide()) {
                BlockUse event = new Use(block, new Person(block.mod, player), Live.place(level, pos));
                for (var run : block.use) block.mod.run("when " + block.id() + " was used", () -> run.accept(event));
            }
            return InteractionResult.SUCCESS;
        }
    }

    private record Use(daggry.api.Block block, Player player, Place place) implements BlockUse {}
}
