package daggry.loader;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class Kinds {
    static final List<String> ALL = List.of("cube", "slab", "stairs", "wall", "fence", "fence_gate", "door", "trapdoor", "pane", "carpet", "pillar", "button", "pressure_plate", "plant", "tall_plant", "crop", "ladder", "torch");
    static final Set<String> PLANTS = Set.of("plant", "tall_plant", "crop");
    static final Set<String> TALL = Set.of("door", "tall_plant");
    static final Set<String> INSIDE = Set.of("plant", "tall_plant", "crop", "button", "pressure_plate", "ladder", "torch");
    static final Set<String> LOW = Set.of("carpet", "trapdoor");
    static final Set<String> THIN = Set.of("torch", "ladder", "button", "pane");
    static final Set<String> SETS = Set.of("door", "trapdoor", "fence_gate", "button", "pressure_plate");
    static final Set<String> SOLID = Set.of("cube", "pillar", "slab", "stairs", "carpet", "wall", "fence", "fence_gate");
    static final Set<String> BLOCKY = Set.of("cube", "pillar", "slab", "stairs", "carpet");
    private static final Set<String> WOODEN = Set.of("slab", "stairs", "fence", "door", "trapdoor", "button", "pressure_plate");

    static List<String> tags(ModBlock block, boolean wood) {
        String shape = block.shape();
        List<String> all = new ArrayList<>();
        if (WOODEN.contains(shape)) all.add((wood ? "wooden_" : "") + (shape.equals("stairs") ? shape : shape + "s"));
        switch (shape) {
            case "wall" -> all.add("walls");
            case "fence_gate" -> all.add(wood ? "fence_gates" : "unstable_bottom_center");
            case "ladder" -> all.add("climbable");
            case "torch" -> all.add("wall_post_override");
            case "carpet" -> all.add("combination_step_sound_blocks");
            case "crop" -> all.addAll(List.of("crops", "maintains_farmland"));
            default -> {}
        }
        if (block.fixed("unbreakable")) all.addAll(List.of("dragon_immune", "wither_immune", "features_cannot_replace", "blocks_wind_charge_explosions"));
        return all;
    }

    static Block make(Body body, BlockBehaviour.Properties properties) {
        return switch (body.shape) {
            case "slab" -> new RealSlab(properties);
            case "stairs" -> new RealStairs(properties);
            case "wall" -> new RealWall(properties);
            case "fence" -> new RealFence(properties);
            case "fence_gate" -> new RealFenceGate(properties);
            case "door" -> new Door(properties);
            case "trapdoor" -> new RealTrapdoor(properties);
            case "pane" -> new RealPane(properties);
            case "carpet" -> new RealCarpet(properties);
            case "pillar" -> new RealPillar(properties);
            case "button" -> new RealButton(properties);
            case "pressure_plate" -> new RealPressurePlate(properties);
            case "plant" -> new Plants.Plant(properties);
            case "tall_plant" -> new Plants.TallPlant(properties);
            case "crop" -> new Plants.Crop(properties);
            case "ladder" -> new RealLadder(properties);
            case "torch" -> new Torch(properties);
            default -> body.front ? new Front(properties) : new Real(properties);
        };
    }

    static String tab(String shape) {
        if (PLANTS.contains(shape)) return "minecraft:natural_blocks";
        return shape.equals("torch") || shape.equals("ladder") ? "minecraft:functional_blocks" : "minecraft:building_blocks";
    }
}
