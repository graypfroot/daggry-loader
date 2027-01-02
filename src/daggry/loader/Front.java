package daggry.loader;

import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

final class Front extends Real {
    Front(Properties properties) {
        super(properties);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> to) {
        super.createBlockStateDefinition(to);
        to.add(BlockStateProperties.HORIZONTAL_FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext at) {
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, at.getHorizontalDirection().getOpposite());
    }

    @Override
    public BlockState rotate(BlockState state, Rotation by) {
        return state.setValue(BlockStateProperties.HORIZONTAL_FACING, by.rotate(state.getValue(BlockStateProperties.HORIZONTAL_FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror by) {
        return rotate(state, by.getRotation(state.getValue(BlockStateProperties.HORIZONTAL_FACING)));
    }
}
