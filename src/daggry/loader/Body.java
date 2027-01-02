package daggry.loader;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.shapes.BooleanOp;

final class Body {
    interface Made {
        Body body();
    }

    static final float ICE = 0.98F;
    static Body making;

    final String shape;
    final Words states;
    final boolean clear, front, ghost;
    volatile ModBlock block;

    Body(ModBlock block, boolean clear) {
        this.block = block;
        this.shape = block.shape();
        this.states = block.states().isEmpty() ? null : new Words(block.states());
        this.front = block.front();
        this.clear = clear;
        this.ghost = block.fixed("walkThrough");
    }

    static Body of(Block block) {
        return block instanceof Made made ? made.body() : null;
    }

    static Body of(BlockState state) {
        return of(state.getBlock());
    }

    static ModBlock block(BlockState state) {
        Body body = of(state);
        return body == null ? null : body.block;
    }

    static String state(BlockState state) {
        Body body = of(state);
        return body == null || body.states == null ? "" : state.getValue(body.states);
    }

    static boolean upper(BlockState state) {
        return state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER;
    }

    static boolean hides(BlockState state, BlockState next, Direction side) {
        if (state.getBlock() != next.getBlock() || !of(state).clear || !Kinds.BLOCKY.contains(of(state).shape)) return false;
        var ours = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).getFaceShape(side);
        var theirs = next.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).getFaceShape(side.getOpposite());
        return !net.minecraft.world.phys.shapes.Shapes.joinIsNotEmpty(ours, theirs, BooleanOp.ONLY_FIRST);
    }

    static boolean plain(Block block) {
        return of(block).shape.equals("cube") && !of(block).ghost;
    }

    static String kind(Block block) {
        Body body = of(block);
        StringBuilder all = new StringBuilder(body == null ? "" : body.shape + (body.ghost ? " ghost" : ""));
        for (Property<?> one : block.getStateDefinition().getProperties()) add(all, one);
        return Integer.toHexString(all.toString().hashCode());
    }

    private static <T extends Comparable<T>> void add(StringBuilder to, Property<T> one) {
        to.append(one.getName()).append(one.getPossibleValues().stream().map(one::getName).toList());
    }
}
