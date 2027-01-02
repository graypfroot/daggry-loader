package daggry.loader;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

final class Plants {
    private static boolean grows(Body body, BlockState ground, boolean normal) {
        List<String> on = body.block.get("grows on");
        if (on == null) return normal;
        String id = Bits.id(ground.getBlock());
        for (String one : on) if (one.startsWith("#") ? Bits.in(ground, one.substring(1)) : one.equals(id)) return true;
        return false;
    }

    static final class Plant extends RealPlant {
        private static final VoxelShape SIZE = Block.box(2, 0, 2, 14, 13, 14);

        Plant(Properties properties) {
            super(properties);
        }

        @Override
        protected boolean mayPlaceOn(BlockState ground, BlockGetter level, BlockPos at) {
            return grows(body(), ground, super.mayPlaceOn(ground, level, at));
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos at, CollisionContext who) {
            return SIZE;
        }
    }

    static final class TallPlant extends RealTallPlant {
        TallPlant(Properties properties) {
            super(properties);
        }

        @Override
        protected boolean mayPlaceOn(BlockState ground, BlockGetter level, BlockPos at) {
            return grows(body(), ground, super.mayPlaceOn(ground, level, at));
        }
    }

    static final class Crop extends RealCrop {
        Crop(Properties properties) {
            super(properties);
        }

        @Override
        protected boolean mayPlaceOn(BlockState ground, BlockGetter level, BlockPos at) {
            return grows(body(), ground, super.mayPlaceOn(ground, level, at));
        }

        @Override
        protected ItemLike getBaseSeedId() {
            return this;
        }
    }
}
