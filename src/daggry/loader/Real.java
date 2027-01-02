package daggry.loader;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.WorldlyContainerHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Fallable;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

class Real extends Block implements Body.Made, Fallable, WorldlyContainerHolder {
    private final Body body;

    Real(Properties properties) {
        super(properties);
        body = Body.making;
    }

    @Override
    public Body body() {
        return body == null ? Body.making : body;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> to) {
        super.createBlockStateDefinition(to);
        if (body().states != null) to.add(body().states);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos at, Player player, BlockHitResult hit) {
        if (!Spots.used(state, level, at, player)) return super.useWithoutItem(state, level, at, player, hit);
        BlockState now = level.getBlockState(at);
        InteractionResult normal = now.getBlock() == this ? super.useWithoutItem(now, level, at, player, hit) : InteractionResult.PASS;
        return normal == InteractionResult.PASS ? InteractionResult.SUCCESS : normal;
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos at, BlockState state, Player by) {
        Spots.mining(state, level, at, by);
        return super.playerWillDestroy(level, at, state, by);
    }

    @Override
    protected void spawnAfterBreak(BlockState state, ServerLevel level, BlockPos at, ItemStack tool, boolean xp, Entity by) {
        super.spawnAfterBreak(state, level, at, tool, xp, by);
        UniformInt amount = Growing.xp(body().block, state);
        if (xp && amount != null) tryDropExperience(level, at, tool, amount);
    }

    @Override
    public WorldlyContainer getContainer(BlockState state, LevelAccessor level, BlockPos at) {
        return level instanceof ServerLevel real ? Spots.box(real, at) : null;
    }

    @Override
    protected boolean hasAnalogOutputSignal(BlockState state) {
        return body().block.inside != null || super.hasAnalogOutputSignal(state);
    }

    @Override
    protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos at, Direction side) {
        Box box = level instanceof ServerLevel real ? Spots.box(real, at) : null;
        return box == null ? super.getAnalogOutputSignal(state, level, at, side) : AbstractContainerMenu.getRedstoneSignalFromContainer(box);
    }

    @Override
    public void onBrokenAfterFall(Level level, BlockPos at, FallingBlockEntity what) {
        Spots.broke(level, at, what.getBlockState());
    }

    @Override
    public boolean canSurvive(BlockState state, LevelReader level, BlockPos at) {
        return body().block.has("falls") || super.canSurvive(state, level, at);
    }

    @Override
    public BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos at, Direction side, BlockPos from, BlockState next, RandomSource random) {
        return body().shape.equals("torch") && !canSurvive(state, level, at) ? net.minecraft.world.level.block.Blocks.AIR.defaultBlockState() : super.updateShape(state, level, ticks, at, side, from, next, random);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos at, CollisionContext who) {
        return body().ghost ? net.minecraft.world.phys.shapes.Shapes.empty() : super.getCollisionShape(state, level, at, who);
    }

    @Override
    public void stepOn(Level level, BlockPos at, BlockState state, Entity who) {
        super.stepOn(level, at, state, who);
        Spots.touched(state, level, at, who, true);
    }

    @Override
    protected void entityInside(BlockState state, Level level, BlockPos at, Entity who, InsideBlockEffectApplier effects, boolean precise) {
        super.entityInside(state, level, at, who, effects, precise);
        Spots.touched(state, level, at, who, false);
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos at, Block by, Orientation from, boolean moved) {
        super.neighborChanged(state, level, at, by, from, moved);
        Spots.around(state, level, at);
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos at, RandomSource random) {
        super.tick(state, level, at, random);
        Spots.fall(state, level, at);
    }

    @Override
    protected boolean isSignalSource(BlockState state) {
        return body().block.powers() || super.isSignalSource(state);
    }

    @Override
    protected int ownSignal(BlockState state, BlockGetter level, BlockPos at) {
        return body().block.powers() ? body().block.power(Body.state(state)) : super.ownSignal(state, level, at);
    }

    @Override
    public float getFriction() {
        return body().block.get("slippery") != null ? Body.ICE : super.getFriction();
    }

    @Override
    public float getBounceRestitution() {
        return body().block.has("bouncy") ? 1 : super.getBounceRestitution();
    }

    @Override
    public void fallOn(Level level, BlockState state, BlockPos at, Entity who, double distance) {
        if (!body().block.has("bouncy") || who.isSuppressingBounce()) super.fallOn(level, state, at, who, distance);
        else who.causeFallDamage(distance, 0, level.damageSources().fall());
    }

    @Override
    public float getExplosionResistance() {
        return explosionResistance;
    }

    @Override
    protected boolean skipRendering(BlockState state, BlockState next, Direction side) {
        return Body.hides(state, next, side) || super.skipRendering(state, next, side);
    }

    @Override
    protected VoxelShape getVisualShape(BlockState state, BlockGetter level, BlockPos at, CollisionContext who) {
        return body().clear ? net.minecraft.world.phys.shapes.Shapes.empty() : super.getVisualShape(state, level, at, who);
    }

    @Override
    protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos at) {
        return body().clear ? 1 : super.getShadeBrightness(state, level, at);
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state) {
        return body().clear && state.getFluidState().isEmpty() || super.propagatesSkylightDown(state);
    }
}
