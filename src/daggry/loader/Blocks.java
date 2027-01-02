package daggry.loader;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.sounds.BlockSoundSet;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.block.state.properties.WoodType;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Blocks {
    static final List<Block> made = new ArrayList<>();

    private static final Set<String> LOCKED = Set.of("minecraft:iron_door", "minecraft:iron_trapdoor");
    private static final Map<String, Body> byId = new HashMap<>();
    private static ResourceKey<BlockSoundSet> sound;

    static void swap(ModBlock block) {
        byId.get(block.id()).block = block;
        sound(block);
    }

    static void register() {
        for (LoadedMod mod : Mods.all) {
            for (ModBlock block : mod.blocks) {
                block.fixed = block.settings();
                if (!block.has("like") || block.get("like").toString().startsWith(mod.id + ":") || like(block) != null) continue;
                Log.bad(block.id() + " can't be like " + block.like() + ", no block called that", null);
                block.forget("like");
            }
            for (ModBlock block : mod.blocks) {
                ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(mod.id, block.path));
                Block like = like(block);
                Body body = Body.making = new Body(block, clear(block));
                byId.put(block.id(), body);
                made.add(Registry.register(BuiltInRegistries.BLOCK, key, Kinds.make(body, properties(body, block, like).setId(key))));
            }
        }
        Body.making = null;
    }

    static Block like(ModBlock block) {
        Identifier like = block.like() == null ? null : Identifier.tryParse(block.like());
        return like == null ? null : BuiltInRegistries.BLOCK.getOptional(like).orElse(null);
    }

    static boolean tall(Block block) {
        return Kinds.TALL.contains(Body.of(block).shape);
    }

    static boolean wood(ModBlock block) {
        if (block.get("tool") != null) return block.get("tool").equals("axe");
        Block like = like(block);
        if (like instanceof ButtonBlock) return !block.like().equals("minecraft:stone_button") && !block.like().equals("minecraft:polished_blackstone_button");
        return like != null && like.defaultBlockState().instrument() == NoteBlockInstrument.BASS;
    }

    static boolean picky(ModBlock block) {
        Block like = like(block);
        return like != null && like.defaultBlockState().requiresCorrectToolForDrops();
    }

    static boolean clear(ModBlock block) {
        Block like = like(block);
        return block.clear() || like != null && !like.defaultBlockState().canOcclude();
    }

    private static BlockBehaviour.Properties properties(Body body, ModBlock block, Block like) {
        String shape = block.shape();
        boolean plant = Kinds.PLANTS.contains(shape), weak = plant || shape.equals("torch");
        sound = plant ? BlockSoundSets.GRASS : weak ? BlockSoundSets.WOOD : BlockSoundSets.STONE;
        BlockBehaviour.Properties to = BlockBehaviour.Properties.of().mapColor(plant ? MapColor.PLANT : Kinds.THIN.contains(shape) ? MapColor.NONE : MapColor.STONE).strength(weak ? 0 : 1.5f).sound(sound);
        if (like != null) {
            copy(like, to);
            if (block.get("tool") == null && picky(block)) to.requiresCorrectToolForDrops();
        }
        if (block.get("hardness") != null) to.strength(block.<Float>get("hardness"));
        if (block.get("unbreakable") != null) to.strength(-1, 3_600_000);
        int light = like == null ? 0 : like.defaultBlockState().getLightEmission();
        to.lightLevel(state -> block.glow(Body.state(state), light));
        if (block.get("tool level") != null) to.requiresCorrectToolForDrops();
        var own = sound(block);
        if (own != null) to.sound(sound = own);
        to.isRedstoneConductor((state, level, at) -> !body.block.powers() && state.isCollisionShapeFullBlock(level, at));
        if (body.clear) to.noOcclusion().isValidSpawn((state, level, at, mob) -> false).isRedstoneConductor((state, level, at) -> false).isSuffocating((state, level, at) -> false).isViewBlocking((state, level, at, box) -> false);
        if (block.has("walkThrough")) {
            to.noCollision();
            if (!shape.equals("carpet")) to.forceSolidOn();
        }
        switch (shape) {
            case "wall", "fence", "fence_gate" -> to.forceSolidOn();
            case "door" -> to.noOcclusion().pushReaction(PushReaction.POPPED);
            case "trapdoor" -> to.noOcclusion().isValidSpawn((state, level, at, mob) -> false);
            case "pane" -> to.noOcclusion();
            case "button", "torch" -> to.noCollision().pushReaction(PushReaction.POPPED);
            case "pressure_plate" -> to.forceSolidOn().noCollision().pushReaction(PushReaction.POPPED);
            case "plant", "tall_plant" -> to.noCollision().offsetType(BlockBehaviour.OffsetType.XZ).pushReaction(PushReaction.POPPED);
            case "crop" -> to.noCollision().randomTicks().pushReaction(PushReaction.POPPED);
            case "ladder" -> to.forceSolidOff().noOcclusion().pushReaction(PushReaction.POPPED);
            default -> {}
        }
        return to;
    }

    static BlockSetType set() {
        ModBlock block = Body.making.block;
        String like = String.valueOf(block.like());
        BlockSetType of = LOCKED.contains(like) ? BlockSetType.IRON : !wood(block) ? BlockSetType.STONE : like.contains("cherry") ? BlockSetType.CHERRY : like.contains("crimson") ? BlockSetType.CRIMSON
            : like.contains("warped") ? BlockSetType.WARPED : like.contains("bamboo") ? BlockSetType.BAMBOO : BlockSetType.DEFAULT_WOOD;
        return new BlockSetType(of.canOpenByHand(), of.canOpenByWindCharge(), of.canButtonBeActivatedByArrows(), of.pressurePlateSensitivity(), sound, of.doorClose(), of.doorOpen(),
            of.trapdoorClose(), of.trapdoorOpen(), of.pressurePlateClickOff(), of.pressurePlateClickOn(), of.buttonClickOff(), of.buttonClickOn());
    }

    static WoodType gate() {
        String like = String.valueOf(Body.making.block.like());
        WoodType of = like.contains("cherry") ? WoodType.CHERRY : like.contains("crimson") ? WoodType.CRIMSON : like.contains("warped") ? WoodType.WARPED : like.contains("bamboo") ? WoodType.BAMBOO : WoodType.OAK;
        return new WoodType(of.name(), set(), sound, of.hangingSignSoundSet(), of.fenceGateClose(), of.fenceGateOpen());
    }

    static int ticks() {
        return wood(Body.making.block) ? 30 : 20;
    }

    private static void copy(Block like, BlockBehaviour.Properties to) {
        BlockState state = like.defaultBlockState();
        to.mapColor(like.defaultMapColor()).strength(like.defaultDestroyTime(), like.getExplosionResistance())
            .friction(like.getFriction()).speedFactor(like.getSpeedFactor()).jumpFactor(like.getJumpFactor());
        state.getSounds().ifPresentOrElse(its -> to.sound(sound = its), to::noSound);
        if (!state.canOcclude()) to.noOcclusion();
        if (state.ignitedByLava()) to.ignitedByLava();
    }

    private static ResourceKey<BlockSoundSet> sound(ModBlock block) {
        String id = block.get("sound");
        if (id == null) return null;
        var found = sound(id);
        if (found == null) Noises.unknown(block, id);
        return found;
    }

    @SuppressWarnings("unchecked")
    private static ResourceKey<BlockSoundSet> sound(String id) {
        try {
            for (Field field : BlockSoundSets.class.getFields()) {
                if (field.get(null) instanceof ResourceKey<?> key && key.identifier().toString().equals(id))
                    return (ResourceKey<BlockSoundSet>) key;
            }
        } catch (IllegalAccessException error) {
            Log.bad("couldn't read the block sounds", error);
        }
        return null;
    }
}
