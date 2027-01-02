package daggry.loader;

import net.minecraft.world.level.block.state.properties.BlockSetType;

final class Door extends RealDoor {
    private final boolean wood = Blocks.wood(Body.making.block);

    Door(Properties properties) {
        super(properties);
    }

    @Override
    public BlockSetType type() {
        return wood ? super.type() : BlockSetType.IRON;
    }
}
