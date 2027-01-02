package daggry.loader;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

final class Torch extends Real {
    private static final EnumProperty<Direction> FACING = EnumProperty.create("facing", Direction.class, side -> side != Direction.DOWN);
    private static final VoxelShape UP = box(6, 0, 6, 10, 10, 10), NORTH = box(5.5, 3, 11, 10.5, 13, 16), SOUTH = box(5.5, 3, 0, 10.5, 13, 5), WEST = box(11, 3, 5.5, 16, 13, 10.5), EAST = box(0, 3, 5.5, 5, 13, 10.5);

    Torch(Properties properties) {
        super(properties);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> to) {
        super.createBlockStateDefinition(to);
        to.add(FACING);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos at, CollisionContext who) {
        return switch (state.getValue(FACING)) {
            case NORTH -> NORTH;
            case SOUTH -> SOUTH;
            case WEST -> WEST;
            case EAST -> EAST;
            default -> UP;
        };
    }

    @Override
    public boolean canSurvive(BlockState state, LevelReader level, BlockPos at) {
        Direction side = state.getValue(FACING);
        BlockPos on = at.relative(side.getOpposite());
        return side == Direction.UP ? canSupportCenter(level, on, side) : level.getBlockState(on).isFaceSturdy(level, on, side);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext at) {
        for (Direction look : at.getNearestLookingDirections()) {
            if (look == Direction.UP) continue;
            BlockState state = defaultBlockState().setValue(FACING, look.getOpposite());
            if (state.canSurvive(at.getLevel(), at.getClickedPos())) return state;
        }
        return null;
    }

    @Override
    public BlockState rotate(BlockState state, Rotation by) {
        return state.setValue(FACING, by.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror by) {
        return rotate(state, by.getRotation(state.getValue(FACING)));
    }

    @Override
    public void animateTick(BlockState state, Level level, BlockPos at, RandomSource random) {
        if (state.getLightEmission() == 0) return;
        Direction side = state.getValue(FACING);
        double off = side == Direction.UP ? 0 : 0.27, x = at.getX() + 0.5 - off * side.getStepX(), y = at.getY() + (off == 0 ? 0.7 : 0.92), z = at.getZ() + 0.5 - off * side.getStepZ();
        level.addParticle(ParticleTypes.SMOKE, x, y, z, 0, 0, 0);
        level.addParticle(ParticleTypes.FLAME, x, y, z, 0, 0, 0);
    }
}
